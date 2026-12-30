import test from 'node:test'
import assert from 'node:assert/strict'
import { investigate, markdown, modelDraft, releaseAt, validTrace } from '../src/investigation.ts'

const now = 1800000000000
const project = { id: 'a', name: 'private-service', revision: 4, gitlabId: '17' }
const target = { project: 'a', revision: 4, from: 'v1', to: 'release/v2', build: '88' }
const event = { project: 'a', at: now - 300000, state: 'done' }
const plan = { stage: 'TEST', targets: [target], history: [event] }
const q = {
  project,
  stage: 'TEST',
  minutes: 60,
  trace: '',
  symptom: '订单回调超时',
  git: true,
  sources: [
    { id: 'other', projectId: 'b', environment: 'TEST' },
    { id: 'test', projectId: 'a', environment: 'TEST', revision: 'current' },
  ],
  plans: [plan],
  incidents: [],
}
const log = (id) => ({
  service: 'private-orders',
  nanos: String(now - 100) + '000000',
  text: JSON.stringify({
    message: 'timeout token=hidden-key',
    level: 'ERROR',
    traceId: id,
    stack_trace:
      'java.lang.RuntimeException: private-message\nCaused by: java.net.SocketTimeoutException: Read timed out',
  }),
})
const traceReport = {
  entry: { id: 'r1', traceId: 'tr-123' },
  summary: {
    elapsed: 250,
    start: now - 200,
    errors: 1,
    warnings: [],
    spans: [
      {
        no: 1,
        layer: 'Database',
        type: 'Exit',
        parents: [],
        duration: 250,
        service: 'private-orders',
        operation: 'private-query',
        error: true,
      },
    ],
    context: {
      logs: {
        status: 'OK',
        events: [{ signal: 'TIMEOUT', node: 1, level: 'ERROR', exception: 'SQLTimeoutException' }],
      },
      performance: { status: 'STABLE', metrics: [] },
      release: { ...target, status: 'done', at: event.at },
    },
  },
}
const note = {
  origin: 'trace',
  id: 'prior',
  notes: { title: 'private-case', cause: '连接池耗尽', solution: '调整并发', verification: '复测通过' },
}
function fixture(overrides = {}) {
  const calls = []
  async function request(path, method = 'GET', body) {
    const key = method + ' ' + path.split('?')[0]
    calls.push({ key, path, body })
    if (key in overrides) return overrides[key](body)
    switch (key) {
      case 'GET projects/a/logs':
        return ['TEST']
      case 'POST projects/a/logs':
        return { lines: [log('tr-123')], limited: true }
      case 'POST traces/query':
        return traceReport
      case 'GET projects/a/release/compare':
        return { commits: ['private-commit'], files: ['private-file'], commitCount: 1, fileCount: 1 }
      case 'GET projects/a/git/commits':
        return []
      case 'GET reviews':
        return []
      case 'GET center/trace/r1/similar':
        return [{ item: note }]
      case 'POST center/search':
        return { items: [note] }
      default:
        throw Error('unhandled ' + key)
    }
  }
  return { request, calls }
}

test('unique symptom joins log evidence, scoped trace, deployed ref pair and deduplicated solutions', async () => {
  const { request, calls } = fixture()
  const result = await investigate(q, request, undefined, now)
  assert.equal(result.trace, 'tr-123')
  assert.equal(result.at, now - 200)
  assert.equal(result.sections.length, 5)
  assert.equal(calls.find((c) => c.key === 'POST projects/a/logs').body.keyword, '')
  assert.deepEqual(calls.find((c) => c.key === 'POST traces/query').body, {
    sourceId: 'test',
    revision: 'current',
    traceId: 'tr-123',
    logs: true,
    baselineDays: 1,
  })
  assert.match(calls.find((c) => c.path.includes('compare')).path, /revision=4&from=v1&to=release%2Fv2/)
  const text = markdown(result)
  assert.match(text, /共同线索 · 超时/)
  assert.match(text, /SocketTimeoutException/)
  assert.match(text, /慢查询/)
  assert.match(text, /private-file/)
  assert.equal(text.match(/private-case/g)?.length, 1)
  assert.doesNotMatch(text, /hidden-key|private-message|RuntimeException/)
  assert.doesNotMatch(modelDraft(result), /private-|tr-123|hidden-key|release\/v2|回调|2027-/)
})

test('multiple matching trace IDs stay separate and never trigger a query for an arbitrary ID', async () => {
  const { request, calls } = fixture({
    'POST projects/a/logs': () => ({ lines: [log('tr-123'), log('tr-1234'), log('tr-123')] }),
  })
  const result = await investigate(q, request, undefined, now)
  assert.deepEqual(result.candidates, ['tr-123', 'tr-1234'])
  assert.equal(result.trace, '')
  assert.ok(!calls.some((c) => c.key === 'POST traces/query'))
  const chosen = await investigate({ ...q, trace: 'tr-123' }, request, undefined, now)
  assert.deepEqual(chosen.candidates, [])
  assert.match(chosen.sections[1].summary, /匹配 2 条/)
  assert.doesNotMatch(markdown(chosen), /tr-1234/)
})

test('explicit ID in text works without Loki and is never looked up against another stage', async () => {
  const { request, calls } = fixture({ 'GET projects/a/logs': () => ['PROD'] })
  const result = await investigate({ ...q, symptom: '接口报错 traceId=tr-123' }, request, undefined, now)
  assert.equal(result.trace, 'tr-123')
  assert.equal(
    calls.some((c) => c.key === 'POST projects/a/logs'),
    false,
  )
  assert.match(markdown(result), /SQLTimeoutException/)
  assert.equal(validTrace('abc/def'), false)
  await assert.rejects(investigate({ ...q, trace: 'x?token=secret' }, request))
  const isolated = fixture()
  await investigate({ ...q, stage: 'UAT', trace: 'tr-123' }, isolated.request, undefined, now)
  assert.ok(!isolated.calls.some((c) => c.key === 'POST traces/query' || c.path.includes('compare')))
})

test('failed integrations return partial evidence, scoped local incidents and dated review fallback', async () => {
  const fail = () => {
    throw Object.assign(Error('private-upstream-text'), { status: 504 })
  }
  const review = {
    kind: 'commits',
    project: project.name,
    at: now - 500,
    id: 'review',
    ref: 'aa123456',
    title: 'old fix',
    findings: 2,
  }
  const { request } = fixture({
    'POST traces/query': fail,
    'GET projects/a/release/compare': fail,
    'POST center/search': fail,
    'GET reviews': () => [
      review,
      { ...review, project: 'other', title: 'unrelated' },
      { ...review, at: now + 1, title: 'future fix' },
    ],
  })
  const incident = {
    stage: 'TEST',
    project: 'a',
    resolved: true,
    title: '超时',
    cause: '锁等待',
    solution: 'local fix',
  }
  const result = await investigate(
    { ...q, incidents: [incident, { ...incident, stage: 'PROD', solution: 'other fix' }] },
    request,
    undefined,
    now,
  )
  const text = markdown(result)
  assert.match(text, /查询超时/)
  assert.match(text, /local fix/)
  assert.match(text, /old fix/)
  assert.doesNotMatch(text, /private-upstream-text|other fix|unrelated|future fix/)
  assert.equal(result.sections[3].link.id, 'review')
})

test('ignore future, unrelated and scheduled events, mark overlap and ties, reject stale project versions', async () => {
  const plans = [
    plan,
    { ...plan, stage: 'PROD', history: [{ ...event, at: now - 50 }] },
    {
      ...plan,
      history: [
        { ...event, state: 'waiting', at: now - 1 },
        { ...event, project: 'b', at: now - 2 },
        { ...event, at: now + 31 },
      ],
    },
  ]
  assert.equal(releaseAt({ ...q, plans }, now, now + 30).at, event.at)
  assert.equal(releaseAt({ ...q, plans: [plan, plan] }, now, now).status, 'AMBIGUOUS')
  assert.equal(releaseAt(q, event.at - 40, event.at + 1).status, 'OVERLAP')
  const { request, calls } = fixture()
  const result = await investigate(
    { ...q, project: { ...project, revision: 5 } },
    request,
    undefined,
    now,
  )
  assert.ok(!calls.some((c) => c.path.includes('compare')))
  assert.match(markdown(result), /配置与发布记录不一致/)
})

test('missing deployment uses only commits from the preceding week and makes no deployment claim', async () => {
  const { request } = fixture({
    'GET projects/a/logs': () => [],
    'GET projects/a/git/commits': () => [
      { number: '1', title: 'prior', date: new Date(now - 1000).toISOString() },
      { number: '2', title: 'after', date: new Date(now + 1000).toISOString() },
      { number: '3', title: 'ancient', date: new Date(now - 8 * 86400000).toISOString() },
    ],
  })
  const result = await investigate({ ...q, plans: [] }, request, undefined, now)
  assert.equal(result.at, now)
  assert.match(result.sections[3].summary, /未核实是否已部署/)
  assert.match(result.sections[3].lines.join(), /prior/)
  assert.doesNotMatch(result.sections[3].lines.join(), /ancient|after/)
})
