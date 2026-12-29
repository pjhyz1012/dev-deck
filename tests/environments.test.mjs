import test from 'node:test'
import assert from 'node:assert/strict'
import { apiLevel, baseAddress, blank, compare, abnormal, matrix } from '../src/environments.ts'

test('groups four stages by service and treats missing data explicitly', () => {
  const a = blank('orders', 'TEST'),
    b = blank('orders', 'PROD')
  assert.equal(compare(a, b), '信息不足')
  const rows = matrix([a, b, blank('users')])
  assert.equal(rows.length, 2)
  assert.equal(rows[0].items.TEST, a)
  assert.equal(compare(a, rows[0].items.DEV), '缺少环境')
  assert.equal(abnormal(a), false)
  for (const health of ['DOWN', 'TIMEOUT', 'ERROR', 'UNKNOWN']) assert.ok(abnormal({ ...a, health }))
})
test('version and commit differences, short SHA and detected values', () => {
  const a = { ...blank(), version: '1.0', commit: 'abcdef0' }
  const b = { ...a, commit: 'ABCDEF012345' }
  assert.match(compare(a, b), /前缀/)
  assert.equal(compare(a, { ...b, commit: '1234567' }), '提交不同')
  assert.equal(compare(a, { ...b, detectedVersion: '2.0' }), '版本不同')
  assert.equal(compare(a, { ...b, detectedVersion: '2.0', detectedCommit: '9876543' }), '版本和提交不同')
  assert.equal(compare(a, { ...b, commit: '' }), '版本一致 · 提交缺失')
  assert.equal(compare(a, a), '一致')
})

test('new environments start closed and online choices override exact deployment defaults', () => {
  const base=baseAddress(' https://orders.intra/app/// ')
  assert.equal(base,'https://orders.intra/app')
  assert.equal(blank().apiAccess,'NONE')
  assert.equal(apiLevel(base,'INHERIT',[base],[base]),'WRITE')
  assert.equal(apiLevel(base,'NONE',[base],[base]),'NONE')
  assert.equal(apiLevel(base,'READ',[base],[base]),'READ')
  assert.equal(apiLevel(base,'WRITE',[],[]),'WRITE')
  assert.equal(apiLevel(base+'/other',undefined,[base],[base]),'NONE')
})
