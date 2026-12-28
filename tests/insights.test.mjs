import assert from 'node:assert/strict'
import test from 'node:test'
import { trend, summarize, changeContext, faultContext } from '../src/insights.ts'

const builds = ['SUCCESS', 'FAILURE', 'UNSTABLE', 'RUNNING'].map((result, i) => ({
  number: i + 1,
  result,
  timestamp: 1000,
  duration: 100 * (i + 1),
}))
test('trend uses completed builds and ends streak on success', () => {
  const data = trend(builds)
  assert.deepEqual([data.failed, data.unstable, data.average, data.streak], [1, 1, 200, 2])
  assert.deepEqual(
    data.rows.map((b) => b.number),
    [3, 2, 1],
  )
  assert.equal(trend([...builds, { number: 5, result: 'SUCCESS', duration: 0 }]).streak, 0)
  assert.equal(trend([]).average, 0)
})
test('troubleshooting isolates older builds, masks logs and keeps leading errors', () => {
  const text = faultContext(
    'demo',
    builds[2],
    builds,
    'ERROR failure token=hidden012\n' + 'v'.repeat(7000),
  )
  assert.match(text, /上一次成功构建 #1/)
  assert.match(text, /ERROR failure/)
  assert.doesNotMatch(text, /#4|hidden012/)
})
test('review checks old and new paths and never includes extra patch fields', () => {
  const diff = {
    limited: false,
    files: [
      {
        from: 'migration.sql',
        path: 'db/v1.sql',
        action: '重命名',
        added: 5,
        removed: 2,
        incomplete: false,
        diff: 'private source',
      },
      { path: 'app.yml', from: '', action: '新增', added: 2, removed: 0, incomplete: false },
    ],
  }
  assert.equal(summarize(diff).added, 7)
  const context = changeContext('mr', diff)
  assert.match(context, /数据库/)
  assert.match(context, /环境或构建/)
  assert.match(context, /未发现测试/)
  assert.doesNotMatch(context, /private source/)
})
