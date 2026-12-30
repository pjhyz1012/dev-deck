export interface ModelSettings {
  url: string
  model: string
  revision: string
  online: boolean
  enabled: boolean
  locked: boolean
  hasKey: boolean
}
export interface Entry {
  id: string
  at: number
  job: string
  number: number
  automatic: boolean
  category: string
  model: string | null
}
export interface Report {
  entry: Entry
  analysis: {
    result: string
    duration: number
    timestamp: number
    previous: { number: number; duration: number; timestamp: number } | null
    partial: boolean
    evidence: { line: number; text: string }[]
    guidance: { hypothesis: string; fix: string; verification: string; unknown: string }
  }
  answer: string | null
}
export type Source = { runId: string } | { projectId: string; revision: number; number: number }
export function preview({ entry: e, analysis: a }: Report) {
  return [
    e.job + ' #' + e.number + ' · ' + a.result + ' · ' + a.duration + ' ms',
    e.category,
    a.previous
      ? '此前成功 #' + a.previous.number + ' · ' + a.previous.duration + ' ms'
      : '缺少可比较的成功记录',
    a.partial ? '日志不完整' : '',
    ...a.evidence.map((x) => 'L' + x.line + ' ' + x.text),
    a.guidance.unknown,
    a.guidance.fix,
    a.guidance.verification,
  ]
    .filter(Boolean)
    .join('\n')
}
