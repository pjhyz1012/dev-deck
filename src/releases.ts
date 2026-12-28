import { stages, type Stage } from './environments.ts'
import type { Project } from './development'
import { mask } from './assistant.ts'

export const states = {
  waiting: '待发布',
  active: '发布中',
  done: '已发布',
  failed: '发布失败',
  reverted: '已回滚',
  cancelled: '已取消',
}
export type State = keyof typeof states
export const transitions: Record<State, State[]> = {
  waiting: ['active', 'cancelled'],
  active: ['done', 'failed'],
  failed: ['active', 'reverted'],
  done: ['reverted'],
  reverted: [],
  cancelled: [],
}
export type Target = {
  project: string
  name: string
  revision: number
  from: string
  to: string
  build: string
}
export type Event = { project: string; state: State; at: number; note: string }
export type Plan = {
  id: string
  title: string
  stage: Stage
  scheduled: number
  targets: Target[]
  rollback: string
  notes: string
  checks: { label: string; done: boolean }[]
  history: Event[]
}
export type Comparison = {
  commits: string[]
  files: string[]
  commitCount: number
  fileCount: number
  partial: boolean
  sameRef: boolean
}
export type Evidence = {
  comparison?: Comparison
  result?: string
  buildError?: string
  gitError?: string
}
export function target(p: Project): Target {
  return { project: p.id, name: p.name, revision: p.revision, from: '', to: '', build: '' }
}
export function plan(id: string, p: Project): Plan {
  return {
    id,
    title: '',
    stage: 'TEST',
    scheduled: Date.now() + 3600000,
    targets: [target(p)],
    rollback: '',
    notes: '',
    checks: [
      '确认版本与构建产物一致',
      '完成测试与依赖检查',
      '核对备份和回滚步骤',
      '确认发布窗口与通知范围',
    ].map((label) => ({ label, done: false })),
    history: [],
  }
}
export function state(p: Plan, id: string): State {
  return p.history.filter((e) => e.project === id).at(-1)?.state || 'waiting'
}
export function summary(p: Plan) {
  const all = p.targets.map((t) => state(p, t.project))
  if (all.every((s) => s === all[0])) return states[all[0]]
  if (all.includes('failed')) return '部分失败'
  if (all.includes('active')) return '发布中'
  if (all.includes('reverted')) return '部分回滚'
  if (all.includes('waiting')) return '部分待发布'
  return '部分发布'
}
const label = (s: string, n: number) => typeof s === 'string' && !!s.trim() && s.length <= n
const date = (n: number) => Number.isSafeInteger(n) && n > 0 && n <= 8640000000000000
export function validRef(v: string) {
  return (
    typeof v === 'string' &&
    /^[\p{L}\p{N}_][\p{L}\p{N}_./+@-]{0,119}$/u.test(v) &&
    !v.includes('..') &&
    !v.includes('//') &&
    !v.endsWith('/')
  )
}
export function validBuild(v: string) {
  return typeof v === 'string' && (v === '' || (/^[1-9]\d{0,9}$/.test(v) && Number(v) <= 2147483647))
}
function validPlan(p: Plan) {
  if (
    !p ||
    !label(p.id, 80) ||
    !label(p.title, 100) ||
    !date(p.scheduled) ||
    !stages.includes(p.stage) ||
    typeof p.rollback !== 'string' ||
    p.rollback.length > 2000 ||
    typeof p.notes !== 'string' ||
    p.notes.length > 6000 ||
    !Array.isArray(p.targets) ||
    !p.targets.length ||
    p.targets.length > 8 ||
    !p.targets.every(
      (t) =>
        t &&
        /^[a-zA-Z0-9_-]{1,80}$/.test(t.project) &&
        typeof t.project === 'string' &&
        label(t.name, 100) &&
        Number.isSafeInteger(t.revision) &&
        t.revision > 0 &&
        validRef(t.from) &&
        validRef(t.to) &&
        t.from !== t.to &&
        validBuild(t.build),
    ) ||
    new Set(p.targets.map((t) => t.project)).size !== p.targets.length ||
    !Array.isArray(p.checks) ||
    !p.checks.length ||
    p.checks.length > 20 ||
    !p.checks.every((c) => c && label(c.label, 100) && typeof c.done === 'boolean') ||
    !Array.isArray(p.history) ||
    p.history.length > 200
  )
    return false
  const seen = new Map<string, State>()
  for (const e of p.history) {
    if (
      !e ||
      !p.targets.some((t) => t.project === e.project) ||
      !date(e.at) ||
      typeof e.note !== 'string' ||
      e.note.length > 500 ||
      !transitions[seen.get(e.project) || 'waiting'].includes(e.state) ||
      (e.state === 'active' && (!p.rollback.trim() || p.checks.some((c) => !c.done))) ||
      (['failed', 'reverted', 'cancelled'].includes(e.state) && !e.note.trim())
    )
      return false
    seen.set(e.project, e.state)
  }
  return true
}
export function validPlans(plans: Plan[]) {
  return (
    Array.isArray(plans) &&
    plans.length <= 100 &&
    plans.every(validPlan) &&
    new Set(plans.map((p) => p.id)).size === plans.length
  )
}
export function blocked(p: Plan, t: Target, result?: string) {
  if (p.checks.some((c) => !c.done)) return '请完成发布前检查'
  if (!p.rollback.trim()) return '请先填写回滚方案'
  if (t.build && result !== 'SUCCESS') return '关联构建尚未核实成功'
  return ''
}
export function transition(p: Plan, t: Target, next: State, note: string, result?: string): Plan {
  const reason = next === 'active' ? blocked(p, t, result) : ''
  if (reason) throw Error(reason)
  const copy = {
    ...p,
    history: [...p.history, { project: t.project, state: next, at: Date.now(), note: note.trim() }],
  }
  if (!validPlan(copy)) throw Error('状态变更无效，请检查记录和操作说明')
  return copy
}
export function releaseContext(p: Plan, evidence: Record<string, Evidence>) {
  const lines = [
    p.title + ' · ' + p.stage + ' · ' + new Date(p.scheduled).toLocaleString('zh-CN'),
    '检查项：' + p.checks.map((c) => (c.done ? '已确认 ' : '待检查 ') + c.label).join('；'),
    '回滚方案：' + (p.rollback || '缺失'),
  ]
  const size = Math.floor(6200 / p.targets.length)
  for (const t of p.targets) {
    const e = evidence[t.project]
    const diff = e?.comparison
    const details = diff
      ? [
          '提交 ' +
            diff.commitCount +
            '，变更文件 ' +
            diff.fileCount +
            (diff.partial ? '，结果不完整' : '') +
            (diff.sameRef ? '，同一引用' : ''),
          ...diff.commits.slice(0, 8),
          ...diff.files.slice(0, 10),
        ].join('\n')
      : '未获得 GitLab 差异'
    const text = mask(
      [
        t.name + ' · ' + t.from + ' → ' + t.to + ' · ' + states[state(p, t.project)],
        t.build ? 'Jenkins #' + t.build + ' ' + (e?.result || '未核实') : '未关联 Jenkins 构建',
        details,
      ].join('\n'),
    )
    lines.push(text.slice(0, size) + (text.length > size ? '…（截断）' : ''))
  }
  return mask(lines.join('\n\n')).slice(0, 11900)
}
