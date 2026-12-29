export const stages = ['DEV', 'TEST', 'UAT', 'PROD'] as const
export type Stage = (typeof stages)[number]
export const healthLabels = {
  UP: '正常',
  DOWN: '异常',
  ERROR: '检查失败',
  TIMEOUT: '超时',
  UNKNOWN: '状态未知',
  UNCHECKED: '未检查',
}
export const apiLabels = { NONE: '关闭', READ: '只读 GET', WRITE: '允许读写' }
export type AccessMode = keyof typeof apiLabels | 'INHERIT'
export function apiLevel(base: string, mode: AccessMode | undefined, reads: string[], writes: string[]) {
  if (mode && mode !== 'INHERIT') return mode
  if (!reads.includes(base)) return 'NONE'
  return writes.includes(base) ? 'WRITE' : 'READ'
}
export function baseAddress(value: string) {
  return value.trim().replace(/\/+$/, '')
}
export type Entry = {
  apiAccess?: AccessMode
  onlineCheck?: boolean
  id: string
  name: string
  stage: Stage
  type: 'ACTUATOR' | 'HEALTH' | 'MANUAL'
  base: string
  version: string
  commit: string
  docs: string
  config: string
  logs: string
  revision: number
  checkedAt: number
  health: keyof typeof healthLabels
  detail: string
  elapsed: number
  detectedVersion: string
  detectedCommit: string
}
export function blank(name = '', stage: Stage = 'DEV'): Entry {
  return {
    id: '',
    name,
    stage,
    type: 'MANUAL',
    apiAccess: 'NONE',
    onlineCheck: false,
    base: '',
    version: '',
    commit: '',
    docs: '',
    config: '',
    logs: '',
    revision: 0,
    checkedAt: 0,
    health: 'UNCHECKED',
    detail: '',
    elapsed: 0,
    detectedVersion: '',
    detectedCommit: '',
  }
}
export function version(e: Entry) {
  return e.detectedVersion || e.version
}
export function commit(e: Entry) {
  return e.detectedCommit || e.commit
}
export function abnormal(e: Entry) {
  return e.health !== 'UP' && e.health !== 'UNCHECKED'
}
export function compare(a?: Entry, b?: Entry) {
  if (!a || !b) return '缺少环境'
  const left = version(a),
    right = version(b)
  const x = commit(a).toLowerCase(),
    y = commit(b).toLowerCase()
  const versions = !!(left && right),
    commits = !!(x && y)
  const diffVersion = versions && left !== right
  const diffCommit = commits && !x.startsWith(y) && !y.startsWith(x)
  if (diffVersion && diffCommit) return '版本和提交不同'
  if (diffVersion) return '版本不同'
  if (diffCommit) return '提交不同'
  if (versions && commits) return x === y ? '一致' : '版本一致 · 提交前缀匹配'
  if (versions) return '版本一致 · 提交缺失'
  if (commits) return x === y ? '提交一致 · 版本缺失' : '提交前缀匹配 · 版本缺失'
  return '信息不足'
}
export function matrix(entries: Entry[]) {
  const map = new Map<string, Partial<Record<Stage, Entry>>>()
  for (const e of entries) {
    if (!map.has(e.name)) map.set(e.name, {})
    map.get(e.name)![e.stage] = e
  }
  return Array.from(map, ([name, items]) => ({ name, items }))
}
