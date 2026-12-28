import assert from 'node:assert/strict'
import test from 'node:test'
import { parseLocal, parseLog, exception, timeline, highlight } from '../src/logs.ts'
import { initial, restore, linkTask, removeIncident } from '../src/model.ts'

test('Java exceptions attach to the originating event and expose deepest cause', () => {
  const rows = parseLocal(
    '10:23:01.002 ERROR traceId=abc-12 service=web failure\njava.lang.IllegalStateException: wrapper\n  at com.example.Web.call(Web.java:13)\nCaused by: java.net.SocketTimeoutException: timed out\n  at app.Order.get(Order.java:9)\n10:23:02 INFO done',
  )
  assert.equal(rows.length, 2)
  assert.ok(parseLog('02:30:15 INFO early').order)
  assert.equal(rows[0].trace, 'abc-12')
  assert.equal(rows[0].service, 'web')
  assert.deepEqual(exception(rows[0].message), {
    depth: 1,
    root: 'java.net.SocketTimeoutException: timed out',
    frame: 'at app.Order.get(Order.java:9)',
  })
  assert.equal(rows[1].level, 'INFO')
})
test('Trace matches are exact, support JSON and W3C, and retain nanosecond order', () => {
  const id = '1234567890abcdef1234567890abcdef'
  const a = parseLog(
    JSON.stringify({ trace_id: id, level: 'warn', message: 'downstream', stack_trace: 'at a.b' }),
    'order',
    '1800000000000000002',
  )
  const b = parseLog('traceparent: 00-' + id + '-0000000000000001-01', 'gateway', '1800000000000000001')
  const c = parseLog('traceId=' + id + '1')
  assert.equal(a.level, 'WARN')
  assert.equal(a.message, 'downstream\nat a.b')
  assert.deepEqual(timeline([a, c, b], id), [b, a])
  assert.equal(parseLog('{broken json').message, '{broken json')
  assert.equal(parseLog('{"timestamp":1e90,"message":"x"}').time, '')
})
test('Highlight is literal and bounded and preserves raw content', () => {
  assert.deepEqual(highlight('[a.*] <script> [A.*]', '[a.*]'), ['', '[a.*]', ' <script> ', '[A.*]', ''])
  const parts = highlight('a'.repeat(500), 'a')
  assert.equal(parts.length, 201)
  assert.equal(parts.join(''), 'a'.repeat(500))
  assert.throws(() => parseLocal('x\n'.repeat(5001)))
  assert.throws(() => parseLocal('中'.repeat(700000)))
})
test('Incident backups validate state, size and IDs and keep old workspaces compatible', () => {
  const item = {
    id: 'i1',
    project: 'p0',
    stage: 'TEST',
    trace: 't1',
    title: 'timeout',
    cause: '',
    solution: 'fix',
    resolved: true,
    updated: 1,
  }
  const read = (incidents) => restore(JSON.stringify({ ...initial(), pins: [], incidents }), [])
  assert.equal(read(undefined).incidents, undefined)
  assert.deepEqual(read([item]).incidents, [item])
  for (const invalid of [
    [item, item],
    [{ ...item, solution: '' }],
    [{ ...item, stage: 'OTHER' }],
    [{ ...item, cause: 'a'.repeat(2001) }],
    [null],
  ])
    assert.throws(() => read(invalid))
})

test('Verification tasks retain their own state and survive unlinking', () => {
  const incident = {
    id: 'case1',
    title: '订单',
    trace: 't42',
    project: 'p',
    stage: 'TEST',
    resolved: false,
    updated: 1,
    cause: '',
    solution: '',
  }
  const w = { ...initial(), pins: [], incidents: [incident] }
  assert.ok(linkTask(w, incident))
  assert.equal(linkTask(w, incident), false)
  const roundtrip = () => restore(JSON.stringify(w), [])
  assert.equal(roundtrip().tasks[0].incidentId, incident.id)
  w.tasks.push({ ...w.tasks[0], id: 'copy' })
  assert.throws(roundtrip)
  w.tasks.pop()
  w.tasks[0].incidentId = 'bad'
  assert.throws(roundtrip)
  w.tasks[0].incidentId = incident.id
  removeIncident(w, incident.id)
  assert.equal(roundtrip().tasks[0].incidentId, undefined)
  assert.equal(roundtrip().tasks[0].title, '验证 TEST · 订单')
})
