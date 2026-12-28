import test from 'node:test'
import assert from 'node:assert/strict'
import { initial, restore } from '../src/model.ts'
import {
  plan,
  target,
  transition,
  state,
  summary,
  releaseContext,
  validBuild,
  validRef,
} from '../src/releases.ts'
const project = { id: 'p1', name: '网关', revision: 1 }
function fixture() {
  const p = plan('r', project)
  p.title = '发布网关'
  p.rollback = '恢复镜像'
  Object.assign(p.targets[0], { from: 'v1', to: 'release/v2', build: '42' })
  p.targets.push({ ...target({ ...project, id: 'p2', name: '订单' }), from: 'abc', to: 'def' })
  return p
}
test('Checklist, rollback plan, build result and per-project transitions', () => {
  let p = fixture()
  const [a, b] = p.targets
  assert.throws(() => transition(p, a, 'active', '', 'SUCCESS'), /检查/)
  p.checks.forEach((c) => (c.done = true))
  assert.throws(() => transition({ ...p, rollback: '' }, a, 'active', '', 'SUCCESS'), /回滚/)
  for (const status of ['RUNNING', 'FAILURE', 'UNKNOWN', undefined])
    assert.throws(() => transition(p, a, 'active', '', status), /构建/)
  p = transition(p, a, 'active', '', 'SUCCESS')
  assert.equal(state(p, b.project), 'waiting')
  assert.throws(() => transition(p, a, 'failed', ''))
  p = transition(p, a, 'failed', '健康检查失败')
  p = transition(p, b, 'cancelled', '等待修复')
  assert.equal(summary(p), '部分失败')
  p = transition(p, a, 'active', '再次上线', 'SUCCESS')
  p = transition(p, a, 'done', '验证通过')
  p = transition(p, a, 'reverted', '业务验证异常')
  assert.equal(state(p, a.project), 'reverted')
  assert.throws(() => transition(p, a, 'active', '', 'SUCCESS'))
  assert.equal(p.history.length, 6)
})
test('Backup checks invalid references, duplicated projects and inconsistent history', () => {
  const p = fixture()
  const read = (releases) => restore(JSON.stringify({ ...initial(), pins: [], releases }), [])
  assert.deepEqual(read([p]).releases, [p])
  assert.throws(() => read([p, p]))
  assert.throws(() => read([{ ...p, targets: [p.targets[0], p.targets[0]] }]))
  assert.throws(() => read([{ ...p, history: [{ project: 'p1', state: 'done', note: '', at: 12 }] }]))
  for (const value of ['../x', 'a&b', 'x=1', 'a//b', 'v1?from=x']) assert.equal(validRef(value), false)
  for (const value of ['0', '1a', '-1', '99999999999']) assert.equal(validBuild(value), false)
})
test('AI context distinguishes missing evidence and partial comparisons and excludes private notes', () => {
  const p = fixture()
  p.notes = 'private-notes'
  const text = releaseContext(p, {
    p1: {
      result: 'FAILURE',
      comparison: {
        commits: ['abc token=hide-it'],
        files: ['db.sql'],
        commitCount: 28,
        fileCount: 1,
        partial: true,
      },
    },
  })
  assert.match(text, /未获得 GitLab 差异/)
  assert.match(text, /结果不完整/)
  assert.match(text, /#42 FAILURE/)
  assert.match(text, /db.sql/)
  assert.doesNotMatch(text, /private-notes|hide-it/)
})
