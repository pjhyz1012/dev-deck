import test from 'node:test'
import assert from 'node:assert/strict'
import { mask, dailyText, commitText } from '../src/assistant.ts'
import { initial, toggleTask, restore } from '../src/model.ts'

test('preview masks common credentials, URL user info and private keys', () => {
  const sample = [
    'Authorization: Bearer hidden001',
    'cookie: session=hidden002; foo=yes',
    'https://name:hidden003@example.invalid/job',
    'DB_PASSWORD="hidden004 abc" {"token":"hidden005"}',
    'sk-hidden006 PRIVATE-TOKEN: hidden007',
    '-----BEGIN RSA PRIVATE KEY-----\nhidden008\n-----END RSA PRIVATE KEY-----',
    'test failed, expected 200, got 404',
  ].join('\n')
  const output = mask(sample)
  assert.doesNotMatch(output, /hidden/)
  assert.match(output, /expected 200, got 404/)
  assert.equal(mask(output), output)
})
test('daily report distinguishes dated personal work, plans and project events', () => {
  const now = new Date(2026, 11, 28, 10)
  const today = new Date(2026, 11, 28, 0, 1)
  const yesterday = new Date(2026, 11, 27, 23, 59)
  const tasks = [
    { title: 'done', done: false },
    { title: 'old', done: true, completedAt: +yesterday },
    { title: 'legacy', done: true },
    { title: 'todo', done: false },
  ]
  toggleTask(tasks[0], +today)
  const changes = [today, yesterday].map((t, i) => ({
    number: 'c' + i,
    author: 'team',
    title: 'fix' + i,
    date: t.toISOString(),
    url: 'secret-url',
  }))
  const builds = [today, yesterday].map((t, i) => ({
    number: i + 1,
    result: 'FAILURE',
    duration: 1000,
    timestamp: +t,
    url: 'secret-url',
  }))
  const text = dailyText(tasks, changes, builds, 'app', now)
  for (const part of ['done', 'todo', 'fix0', '#1', 'team', 'app']) assert.ok(text.includes(part))
  assert.doesNotMatch(text, /old|legacy|fix1|#2|secret-url/)
  assert.doesNotMatch(commitText(changes), /secret-url/)
  toggleTask(tasks[0])
  assert.equal(tasks[0].completedAt, undefined)
  assert.equal(dailyText([tasks[2]], [], [], 'app', now), '')
})
test('old snapshots remain valid and completion time is checked', () => {
  const w = initial()
  const read = () => restore(JSON.stringify(w), w.pins)
  assert.deepEqual(read(), w)
  toggleTask(w.tasks[0])
  assert.deepEqual(read(), w)
  w.tasks[0].completedAt = -1
  assert.throws(read)
})
