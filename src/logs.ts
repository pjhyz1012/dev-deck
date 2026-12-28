import { stages, type Stage } from './environments.ts'

export type SourceLine = { nanos: string; service: string; text: string }
export type LogEntry = {
  text: string
  time: string
  order: string
  service: string
  trace: string
  level: string
  message: string
}
export type Incident = {
  id: string
  project: string
  stage: Stage
  title: string
  trace: string
  cause: string
  solution: string
  resolved: boolean
  updated: number
}
export type IncidentTarget = Pick<Incident, 'stage' | 'trace' | 'id'>
export function validIncident(r: Incident) {
  return (
    !!r &&
    [r.id, r.project, r.title].every((v) => typeof v === 'string' && v.trim() && v.length <= 120) &&
    stages.includes(r.stage) &&
    typeof r.trace === 'string' &&
    r.trace.length <= 128 &&
    [r.cause, r.solution].every((v) => typeof v === 'string' && v.length <= 2000) &&
    typeof r.resolved === 'boolean' &&
    (!r.resolved || !!r.solution.trim()) &&
    Number.isSafeInteger(r.updated) &&
    r.updated > 0 &&
    r.updated <= 8640000000000000
  )
}

function fields(text: string): Record<string, unknown> {
  if (text.trimStart().startsWith('{')) {
    try {
      return JSON.parse(text)
    } catch {
      /* Keep malformed JSON as plain text. */
    }
  }
  return {}
}
function string(...values: unknown[]) {
  return values.find((v): v is string => typeof v === 'string' && !!v) || ''
}
const levels = /\b(ERROR|FATAL|SEVERE|WARN(?:ING)?|INFO|DEBUG|TRACE)\b/i
const traceField =
  /\b(?:trace[._-]?id|x-b3-traceid)["']?\s*[:=]\s*["']?([a-z0-9._:-]{1,128})(?![a-z0-9._:-])/i
const timestamp = /\b(?:(\d{4}-\d\d-\d\d)[T ])?\d\d:\d\d:\d\d(?:[.,]\d{1,9})?(?:Z|[+-]\d\d:\d\d)?/
function clock(ms: number) {
  return (
    new Date(ms).toLocaleString('sv-SE', { hour12: false }) + '.' + String(ms % 1000).padStart(3, '0')
  )
}
export function parseLog(text: string, service = '', nanos = ''): LogEntry {
  const obj = fields(text)
  const message = string(obj.message, obj.msg, text)
  const stack = string(obj.stack_trace, obj.stackTrace, obj.stack, obj.exception)
  const trace = string(
    obj.traceId,
    obj.trace_id,
    obj.traceID,
    obj['trace.id'],
    text.match(traceField)?.[1],
    text.match(/\btraceparent["']?\s*[:=]\s*["']?00-([0-9a-f]{32})-/i)?.[1],
  )
  const level = string(obj.level, obj.severity, obj.logLevel, text.match(levels)?.[1]).toUpperCase()
  const stamp = obj['@timestamp'] ?? obj.timestamp ?? obj.time
  const time = string(stamp, text.match(timestamp)?.[0])
  const ms = nanos
    ? Number(nanos.slice(0, 13))
    : typeof stamp === 'number'
      ? stamp < 1e11
        ? stamp * 1000
        : stamp
      : Date.parse((/^\d\d:/.test(time) ? '1970-01-02T' : '') + time.replace(',', '.').replace(' ', 'T'))
  const valid = Number.isFinite(ms) && ms >= 0 && ms < 8640000000000000
  const body = stack ? message + '\n' + stack : message
  return {
    text,
    message: body,
    time: valid && (nanos || typeof stamp === 'number') ? clock(ms) : time,
    order: nanos || (valid ? String(ms).padStart(13, '0') + '000000' : ''),
    service: string(
      service,
      obj.service,
      obj.service_name,
      obj['service.name'],
      obj.app,
      text.match(/\b(?:service|app)=([^\s,;\]]+)/)?.[1],
    ).slice(0, 128),
    trace: /^[a-z0-9._:-]{1,128}$/i.test(trace) ? trace : '',
    level: /^(ERROR|SEVERE|FATAL)$/.test(level)
      ? 'ERROR'
      : /^WARN(ING)?$/.test(level)
        ? 'WARN'
        : /^(DEBUG|TRACE|INFO)$/.test(level)
          ? level
          : /\b\w+(Exception|Error)\b/.test(body)
            ? 'ERROR'
            : 'OTHER',
  }
}
export function parseLocal(input: string) {
  if (new TextEncoder().encode(input).length > 2 * 1024 * 1024) throw Error('最多导入 2 MiB 文本')
  const groups: string[][] = []
  for (const line of input.split(/\r?\n/)) {
    if (!line.trim()) continue
    if (
      groups.length &&
      /^\s*(?:at\s+\S+|Caused by:|Suppressed:|\.\.\. \d+ more|(?:[\w$]+\.)*[\w$]+(?:Exception|Error)(?:\s*:|$))/.test(
        line,
      )
    )
      groups[groups.length - 1].push(line)
    else groups.push([line])
    if (groups.length > 5000) throw Error('最多导入 5000 条日志，请缩小范围')
  }
  if (!groups.length) throw Error('请先粘贴日志或选择文本文件')
  return groups.map((group) => parseLog(group.join('\n')))
}
export function exception(text: string) {
  const lines = text.split('\n').map((v) => v.trim())
  const causes = lines.filter((line) => line.startsWith('Caused by:'))
  const first = lines.find((line) => /\b\w+(?:Exception|Error)\b/.test(line))
  const root = causes.at(-1) || first || ''
  const frame = lines.slice(lines.lastIndexOf(root) + 1).find((v) => v.startsWith('at '))
  return { root: root.replace(/^Caused by:\s*/, ''), frame, depth: causes.length }
}
export function timeline(rows: LogEntry[], trace: string) {
  const events = rows.filter((row) => row.trace === trace)
  return events.every((row) => row.order)
    ? events.sort((a, b) => a.order.localeCompare(b.order))
    : events
}
export function highlight(text: string, keyword: string) {
  if (!keyword) return [text]
  const re = new RegExp('(' + keyword.replace(/[.*+?^{}$()|[\]\\]/g, '\\$&') + ')', 'gi')
  // Bound DOM nodes for very repetitive log lines.
  const parts = text.split(re, 200)
  if (parts.length === 200) parts.push(text.slice(parts.join('').length))
  return parts
}
