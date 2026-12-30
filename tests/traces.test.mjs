import test from 'node:test'
import assert from 'node:assert/strict'
import { findings, evidence, ms } from '../src/traces.ts'

const root = {
  no: 1,
  service: 'private-api',
  operation: 'GET /orders',
  type: 'Entry',
  layer: 'Http',
  offset: 0,
  duration: 380,
  parents: [],
  error: true,
}
const child = {
  ...root,
  no: 2,
  service: 'private-store',
  type: 'Exit',
  layer: 'Database',
  offset: 40,
  duration: 302,
  parents: [1],
}
const data = {
  entry: { name: 'project', traceId: 'trace-private' },
  summary: { elapsed: 380, errors: 2, spans: [root, child], warnings: [] },
}
test('Prioritize downstream errors and longest exit. Skip unknown timing.', () => {
  const { focus, slow, notes } = findings(data)
  assert.equal(focus.no, 2)
  assert.equal(slow.no, 2)
  assert.match(notes.join(' '), /数据库/)
  assert.equal(ms(null), '耗时未知')
  assert.equal(ms(0), '0 ms')
  const missing = findings({
    summary: { elapsed: 0, spans: [{ ...child, duration: null, error: null }] },
  })
  assert.equal(missing.slow, undefined)
  assert.doesNotMatch(missing.notes.join(' '), /NaN|Infinity/)
})
test('AI drafts omit raw service and trace identifiers, preserve evidence references', () => {
  assert.doesNotMatch(evidence(data), /private|project/)
  assert.match(evidence(data), /服务2.*父节点 1/)
  assert.match(evidence(data, false), /private-store/)
})

test('Follow unmarked intermediate spans and terminate on inconsistent references', () => {
  const middle = { ...root, no: 3, error: false, parents: [1] }
  const leaf = { ...child, parents: [3] }
  assert.equal(findings({ summary: { elapsed: 380, spans: [root, middle, leaf] } }).focus.no, 2)
  assert.ok(
    findings({ summary: { elapsed: 380, spans: [{ ...root, parents: [2] }, middle, leaf] } }).focus,
  )
})

test('Trace context keeps evidence but excludes version identifiers from the AI draft', () => {
  const context = {
    logs: {
      status: 'OK',
      queried: 1,
      services: 1,
      events: [
        { node: 2, offset: 40, level: 'ERROR', signal: 'TIMEOUT', exception: 'SQLTimeoutException' },
      ],
    },
    performance: {
      status: 'ELEVATED',
      node: 1,
      end: 900000000,
      baselineEnd: 813600000,
      metrics: [
        { key: 'p95', current: 632, baseline: 201, pairs: 12, elevated: true },
        { key: 'error', current: null, baseline: null, pairs: 2, elevated: false },
      ],
    },
    release: { status: 'done', at: 800000000, from: 'private-v1', to: 'private-v2', build: '12345' },
  }
  const payload = { ...data, summary: { ...data.summary, start: 899900000, context } }
  const draft = evidence(payload)
  assert.match(draft, /SQLTimeoutException/)
  assert.match(draft, /632 ms/)
  assert.match(draft, /样本不足/)
  assert.match(draft, /已登记发布成功/)
  assert.doesNotMatch(draft, /private|12345|NaN|Infinity/)
  assert.match(evidence(payload, false), /private-v2/)
})

test('Release hints distinguish version mixing from changes between comparable windows', async () => {
  const { releaseHint } = await import('../src/traceContext.ts')
  const hint = (at, status = 'done') =>
    releaseHint({
      performance: { status: 'ELEVATED', metrics: [{}], end: 90000000, baselineEnd: 3600000 },
      release: { status, at },
    })
  assert.match(hint(89900000), /多个版本/)
  assert.match(hint(3000000), /基线可能混合/)
  assert.match(hint(1000000), /早于两个/)
  assert.match(hint(4000000), /指标升高/)
  assert.equal(hint(4000000, 'reverted'), '')
})
