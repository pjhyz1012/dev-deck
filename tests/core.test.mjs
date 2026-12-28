import test from 'node:test'
import assert from 'node:assert/strict'
import { transform, modes, timestamp } from '../src/transforms.ts'
import { initial, restore, move, checkUrl } from '../src/model.ts'

test('JSON keeps numeric precision, escapes, duplicate keys and nested arrays', async () => {
  const json = String.raw`{"id":90071992547409931234,"id":"x : \"},","a":[[],{},true,null,-2.0e+3]}`
  const pretty = await transform('json', json, 0)
  assert.match(pretty, /\n  "id": 90071992547409931234,/)
  assert.equal(await transform('json', pretty, 1), json)
  await assert.rejects(transform('json', '{"id":}', 0))
})
test('Unicode, UTF-8 Base64 and URL components round trip', async () => {
  for (const id of ['unicode', 'base64', 'url']) {
    const sample = '中文🧰 +/=%?\n'
    assert.equal(await transform(id, await transform(id, sample, 0), 1), sample)
  }
  await assert.rejects(transform('base64', '!', 1))
})
test('time conversion supports seconds and milliseconds', async () => {
  assert.equal(timestamp('1735689600'), timestamp('1735689600000'))
  assert.match(timestamp('1735689600'), /2025-01-01T00:00:00.000Z/)
  assert.throws(() => timestamp('12345'))
  assert.match(await transform('time', '2025-02-28 10:00:00', 1), /\d{13} 毫秒/)
  await assert.rejects(transform('time', '2025-02-29 10:00:00', 1))
})
test('UUIDs are v4 and count is bounded', async () => {
  const values = (await transform('uuid', '32', 0)).split('\n')
  assert.equal(new Set(values).size, 32)
  for (const v of values)
    assert.match(v, /^[\da-f]{8}-[\da-f]{4}-4[\da-f]{3}-[89ab][\da-f]{3}-[\da-f]{12}$/)
  await assert.rejects(transform('uuid', '1001', 0))
})
test('SQL formatting and IN literals', async () => {
  assert.match(await transform('sql', 'select id from table1 where id=1', 0), /SELECT[\s\S]*FROM/)
  assert.equal(await transform('list', "o'neil\nabc", 0), "IN ('o''neil', 'abc')")
  await assert.rejects(transform('list', '1\n2;drop', 1))
  assert.equal(await transform('lines', 'a\nb\na', 0), 'a\nb')
})
test('shortcut URLs only allow HTTP(S) without user info', () => {
  for (const input of [
    'javascript:alert(1)',
    'data:text/plain,hi',
    'file:///test',
    '//host',
    'https://a:b@host',
    'http://',
    'http://a b',
  ])
    assert.equal(checkUrl(input), false, input)
  for (const input of ['http://localhost:8080/api', 'https://intranet/#/home'])
    assert.ok(checkUrl(input))
})
test('workspace snapshots round-trip and reject unsafe imports', () => {
  const w = initial()
  const read = () => restore(JSON.stringify(w), Object.keys(modes))
  assert.deepEqual(read(), w)
  w.apps[0].urls.PROD = 'javascript:alert(1)'
  assert.throws(read)
  w.apps[0].urls.PROD = 'https://example.invalid'
  w.tasks[0].id = w.apps[0].id
  assert.throws(read)
})
test('reorder handles first, last and invalid indices', () => {
  const list = ['a', 'b', 'c']
  move(list, 0, 2)
  move(list, -1, 1)
  move(list, 1, 3)
  assert.deepEqual(list, ['b', 'c', 'a'])
})
test('task reminders survive exports and reject invalid deadlines or status', () => {
  const w = initial()
  const task = w.tasks[0]
  const read = () => restore(JSON.stringify(w), Object.keys(modes))
  task.dueAt = Date.now()
  task.reminder = 'archive'
  assert.deepEqual(read(), w)
  task.reminder = 'invalid'
  assert.throws(read)
  task.reminder = 'read'
  for (const due of [undefined, 0, -1, 1.5, '1234', 8640000000000001]) {
    task.dueAt = due
    assert.throws(read)
  }
})
