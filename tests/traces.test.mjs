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
