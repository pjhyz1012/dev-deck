import { contextText, type TraceContext } from './traceContext.ts'
export type TraceTarget = { project: string; stage: string; traceId: string }
export type TraceSource = {
  id: string
  revision: string
  projectId: string
  environment: string
  services: string[]
  url: string
  hasToken: boolean
}
export type TraceEntry = {
  id: string
  at: number
  traceId: string
  name: string
  imported: boolean
  elapsed: number
  errors: number
}
export type Span = {
  no: number
  service: string
  operation: string
  type: string
  layer: string
  error: boolean | null
  offset: number
  duration: number | null
  parents: number[]
  incomplete: boolean
}
export type TraceReport = {
  entry: TraceEntry
  summary: {
    start: number
    elapsed: number
    errors: number
    services: number
    spans: Span[]
    warnings: string[]
    context?: TraceContext | null
  }
}

export const ms = (value: number | null) =>
  value === null ? '耗时未知' : value < 1000 ? value + ' ms' : +(value / 1000).toFixed(3) + ' s'
export const kind = (s: Span) =>
  (({ Entry: '入口', Exit: '出口', Local: '本地' })[s.type] || '未知') + ' · ' + s.layer
export function findings({ summary }: TraceReport) {
  const { spans, elapsed } = summary
  const failed = spans.filter((s) => s.error)
  // An unmarked client span can sit between two marked server spans. Follow every visible
  // parent link, visiting each node at most once even for cyclic or incomplete imports.
  const byNo = new Map(spans.map((s) => [s.no, s]))
  const parents = new Set<number>()
  const pending = failed.flatMap((s) => s.parents)
  while (pending.length) {
    const id = pending.pop()!
    if (parents.has(id)) continue
    parents.add(id)
    pending.push(...(byNo.get(id)?.parents || []))
  }
  const focus = failed.find((s) => !parents.has(s.no)) || failed[0]
  const ranked = spans.filter((s) => s.duration !== null).sort((a, b) => b.duration! - a.duration!)
  const slow = ranked.find((s) => s.type === 'Exit') || ranked[0]
  const advice: Record<string, string> = {
    Database: '对照数据库慢查询、锁等待和连接池使用情况。',
    Cache: '检查缓存命中率、连接池等待和超时记录。',
    MQ: '核对消息投递确认、消费积压和重试记录。',
    Http: '核对同一时间的下游响应码、超时和重试记录。',
    RPCFramework: '检查调用方超时设置和服务提供方日志。',
  }
  const notes: string[] = []
  if (focus)
    notes.push('先查 #' + focus.no + ' ' + focus.service + ' 的异常日志。错误可能沿调用关系向上传播。')
  else notes.push('可见节点未标记异常。请结合响应结果及历史耗时判断。')
  if (slow && slow.duration! > 0 && elapsed > 0)
    notes.push(
      (slow.type === 'Exit' ? '耗时最长的出口' : '耗时最长的节点') +
        ' #' +
        slow.no +
        ' 用时 ' +
        ms(slow.duration) +
        '，占可见时间范围的 ' +
        Math.round((100 * slow.duration!) / elapsed) +
        '%。',
    )
  if (focus || slow)
    notes.push(advice[(focus || slow).layer] || '核对应用日志和近期发布记录，确认问题是否可复现。')
  return { focus, slow, notes }
}

// The model draft intentionally omits the trace ID, project, endpoint URL, service names and absolute times.
export function evidence(r: TraceReport, anonymous = true) {
  const { spans, elapsed, errors, warnings } = r.summary
  const { focus, slow, notes } = findings(r)
  const names = [...new Set(spans.map((s) => s.service))]
  const context = r.summary.context
  const linked = context
    ? [context.performance.node, ...context.logs.events.map((e) => e.node)].map((n) =>
        spans.find((s) => s.no === n),
      )
    : []
  const chosen = [...new Set([focus, slow, ...linked, ...spans.filter((s) => s.error), ...spans])]
    .filter((s): s is Span => !!s)
    .slice(0, 24)
    .sort((a, b) => a.no - b.no)
  return [
    '可见范围 ' + ms(elapsed) + ' · ' + spans.length + ' 个节点 · ' + errors + ' 个异常',
    ...warnings,
    ...(context ? contextText(context, r.summary.start, anonymous) : []),
    ...(anonymous ? [] : notes),
    chosen.length < spans.length ? '仅列出部分节点，优先展示异常和长耗时调用。' : '',
    ...chosen.map((s) =>
      [
        '#' + s.no,
        anonymous ? '服务' + (names.indexOf(s.service) + 1) : s.service,
        kind(s),
        s.operation,
        '+' + ms(s.offset),
        ms(s.duration),
        s.error === null ? '状态未知' : s.error ? '异常' : '未标记异常',
        s.parents.length ? '父节点 ' + s.parents.join(',') : '',
        s.incomplete ? '关联不完整' : '',
      ]
        .filter(Boolean)
        .join(' · '),
    ),
  ]
    .filter(Boolean)
    .join('\n')
}
