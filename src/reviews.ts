import { changeContext, type Diff } from './insights.ts'

export type GitKind = 'merges' | 'commits'
export type ReviewTarget = { projectId: string; revision: number; kind: GitKind; ref: string }
export interface ReviewEntry {
  id: string
  at: number
  project: string
  kind: GitKind | 'patch'
  ref: string
  sha: string
  title: string
  author: string
  pipeline: string
  files: number
  findings: number
  checks: number
}
export type Level = 'HIGH' | 'MEDIUM' | 'LOW'
export const levels = { HIGH: '高', MEDIUM: '中', LOW: '低' }
export const areas = {
  API: '接口契约',
  SERVICE: '业务逻辑',
  DATA: '数据访问',
  DATABASE: '数据库迁移',
  SHARED: '共享代码',
  CONFIG: '环境配置',
  BUILD: '依赖与构建',
  FRONTEND: '前端',
  TEST: '测试',
  OTHER: '其他文件',
}
export type Review = {
  entry: ReviewEntry
  report: Diff & {
    findings: { path: string; line: number; removed: boolean; reason: string; level: Level }[]
    findingsLimited: boolean
    impact: {
      groups: { module: string; area: keyof typeof areas; paths: string[] }[]
      references: { fromPath: string; line: number; toPath: string }[]
      referencesLimited: boolean
      checks: string[]
    }
  }
  completed: number[]
  version: number
}
export function caption(e: ReviewEntry) {
  return e.kind === 'patch' ? '手动导入' : e.project + ' · ' + e.ref
}
export function reviewContext({ entry, report }: Review) {
  return [
    caption(entry),
    entry.sha,
    entry.title,
    '按可见差异推断，尚未验证。' +
      (report.limited || report.findingsLimited || report.impact.referencesLimited
        ? '部分内容未展示。'
        : ''),
    ...report.findings.map(
      (f) =>
        levels[f.level] +
        ' · ' +
        f.path +
        ' ' +
        (f.removed ? '旧' : '新') +
        ' L' +
        f.line +
        ' ' +
        f.reason,
    ),
    ...report.impact.groups.map(
      (g) => g.module + ' · ' + areas[g.area] + ' · ' + g.paths.length + ' 个文件',
    ),
    ...report.impact.references.map((r) => r.fromPath + ' L' + r.line + ' 引用 ' + r.toPath),
    ...report.impact.checks,
    changeContext('文件清单', report),
  ]
    .filter(Boolean)
    .join('\n')
}
