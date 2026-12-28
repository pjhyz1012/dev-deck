import { differences } from './diff.ts'
import { uid } from './model.ts'

export const modes = {
  json: ['格式化', '压缩'],
  time: ['时间戳转日期', '日期转时间戳'],
  sql: ['MySQL', 'PostgreSQL', 'SQL'],
  base64: ['编码', '解码'],
  url: ['编码', '解码'],
  uuid: ['生成 UUID'],
  lines: ['去重', '升序', '降序', '去空行'],
  unicode: ['转 Unicode', '还原文本'],
  xml: ['格式化', '压缩'],
  list: ['文本转 SQL IN', '数字转 SQL IN'],
  diff: ['JSON 对比', '文本逐行对比'],
  hex: ['转 Hex', '还原 UTF-8'],
  html: ['转义', '还原'],
  query: ['参数转 JSON', 'JSON 转参数'],
}
export type ToolId = keyof typeof modes

export function timestamp(text: string) {
  const value = text.trim()
  if (!/^-?(?:\d{10}|\d{13}|0)$/.test(value)) throw Error('请输入 10 位秒或 13 位毫秒时间戳')
  const date = new Date(Number(value) * (value.replace('-', '').length === 10 ? 1000 : 1))
  return (
    date.toLocaleString('sv-SE', { hour12: false }) + '（本地时间）\n' + date.toISOString() + '（UTC）'
  )
}
export function jsonFormat(input: string, compact: boolean) {
  // Validate with the native parser but keep original tokens, including long IDs and duplicate keys.
  JSON.parse(input)
  const tokens = input.match(/"(?:\\.|[^"\\])*"|[^\s{}[\],:]+|[{}[\],:]/g)!
  if (compact) return tokens.join('')
  let depth = 0
  const line = () => '\n' + '  '.repeat(depth)
  return tokens
    .map((t, i) => {
      if (t === '{' || t === '[') {
        if (tokens[i + 1] === '}' || tokens[i + 1] === ']') return t
        if (++depth > 256) throw Error('嵌套层级过深')
        return t + line()
      }
      if (t === '}' || t === ']') {
        if (tokens[i - 1] === '{' || tokens[i - 1] === '[') return t
        depth--
        return line() + t
      }
      return t === ',' ? ',' + line() : t === ':' ? ': ' : t
    })
    .join('')
}
function formatXml(text: string, compact: boolean) {
  if (/<!DOCTYPE/i.test(text)) throw Error('不支持含 DOCTYPE 的文档')
  const doc = new DOMParser().parseFromString(text, 'application/xml')
  if (doc.querySelector('parsererror')) throw Error('XML 格式错误，请检查标签或命名空间')
  function indent(el: Element, level: number) {
    if (level > 256) throw Error('嵌套层级过深')
    if (!el.children.length || el.getAttribute('xml:space') === 'preserve') return
    const nodes = Array.from(el.childNodes)
    if (nodes.some((n) => n.nodeType === 4 || (n.nodeType === 3 && n.textContent?.trim()))) return
    for (const n of nodes) {
      if (n.nodeType === 3) {
        n.remove()
        continue
      }
      if (n.nodeType === 1) indent(n as Element, level + 1)
      if (!compact) el.insertBefore(doc.createTextNode('\n' + '  '.repeat(level + 1)), n)
    }
    if (!compact) el.append(doc.createTextNode('\n' + '  '.repeat(level)))
  }
  indent(doc.documentElement, 0)
  return new XMLSerializer().serializeToString(doc)
}
export async function transform(id: ToolId, input: string, mode: number, other = '') {
  if (id !== 'uuid' && !input.length) throw Error('请先输入内容')
  if (input.length > 500000) throw Error('单次输入请控制在 50 万字符以内')
  switch (id) {
    case 'json':
      return jsonFormat(input, !!mode)
    case 'diff':
      if (other.length > 500000) throw Error('右侧输入请控制在 50 万字符以内')
      return differences(input, other, mode ? 'text' : 'json')
    case 'hex': {
      if (!mode)
        return Array.from(new TextEncoder().encode(input), (n) => n.toString(16).padStart(2, '0')).join(
          ' ',
        )
      const hex = input.replace(/\s/g, '')
      if (!/^[\da-f]+$/i.test(hex) || hex.length % 2) throw Error('请输入偶数位十六进制字符')
      return new TextDecoder('utf-8', { fatal: true }).decode(
        Uint8Array.from(hex.match(/../g)!, (part) => parseInt(part, 16)),
      )
    }
    case 'html': {
      const pairs: Record<string, string> = {
        '&': '&amp;',
        '<': '&lt;',
        '>': '&gt;',
        '"': '&quot;',
        "'": '&#39;',
      }
      if (!mode) return input.replace(/[&<>"']/g, (k) => pairs[k])
      const back: Record<string, string> = Object.fromEntries(
        Object.entries(pairs).map(([k, v]) => [v, k]),
      )
      return input.replace(
        /&(?:amp|lt|gt|quot|apos|#\d+|#x[\da-fA-F]+);/g,
        (k) =>
          back[k] ??
          (k === '&apos;'
            ? "'"
            : String.fromCodePoint(parseInt(k.slice(k[2] === 'x' ? 3 : 2, -1), k[2] === 'x' ? 16 : 10))),
      )
    }
    case 'query': {
      if (!mode) {
        const params = new URLSearchParams(
          input
            .trim()
            .replace(/^.*?\?/, '')
            .split('#')[0],
        )
        const data: Record<string, string | string[]> = Object.create(null)
        for (const [key, value] of params) {
          if (data[key] === undefined) data[key] = value
          else if (typeof data[key] === 'string') data[key] = [data[key], value]
          else data[key].push(value)
        }
        return JSON.stringify(data, null, 2)
      }
      const data = JSON.parse(input)
      if (!data || typeof data !== 'object' || Array.isArray(data)) throw Error('请输入参数对象')
      const params = new URLSearchParams()
      for (const [key, v] of Object.entries(data))
        for (const val of Array.isArray(v) ? v : [v]) {
          if (typeof val === 'object' || (typeof val === 'number' && !Number.isSafeInteger(val)))
            throw Error('请将嵌套值、小数和长整数改为字符串')
          params.append(key, String(val))
        }
      return params.toString()
    }
    case 'xml':
      return formatXml(input, !!mode)
    case 'sql': {
      const { format } = await import('sql-formatter')
      return format(input, {
        language: (['mysql', 'postgresql', 'sql'] as const)[mode],
        keywordCase: 'upper',
      })
    }
    case 'time': {
      if (!mode) return timestamp(input)
      const value = input.trim().replace(' ', 'T')
      const date = new Date(value)
      if (
        !/^\d{4}-\d\d-\d\dT\d\d:\d\d(:\d\d(\.\d{1,3})?)?$/.test(value) ||
        isNaN(+date) ||
        date.toLocaleString('sv-SE', { hour12: false }).replace(' ', 'T').slice(0, 16) !==
          value.slice(0, 16)
      )
        throw Error('请输入有效的本地日期时间，例如 2026-01-01 08:00:00')
      return Math.floor(+date / 1000) + ' 秒\n' + +date + ' 毫秒'
    }
    case 'uuid': {
      const count = Number(input || 1)
      if (!Number.isInteger(count) || count < 1 || count > 1000)
        throw Error('生成数量应为 1 至 1000 的整数')
      return Array.from({ length: count }, uid).join('\n')
    }
    case 'url':
      return mode ? decodeURIComponent(input) : encodeURIComponent(input)
    case 'base64': {
      if (mode)
        return new TextDecoder('utf-8', { fatal: true }).decode(
          Uint8Array.from(atob(input), (c) => c.charCodeAt(0)),
        )
      return btoa(Array.from(new TextEncoder().encode(input), (b) => String.fromCharCode(b)).join(''))
    }
    case 'unicode':
      return mode
        ? input.replace(/\\u([\da-f]{4})/gi, (_, v) => String.fromCharCode(parseInt(v, 16)))
        : input
            .split('')
            .map((c) => '\\u' + c.charCodeAt(0).toString(16).padStart(4, '0'))
            .join('')
    case 'lines': {
      const lines = input.split(/\r?\n/)
      if (mode === 0) return [...new Set(lines)].join('\n')
      if (mode === 3) return lines.filter((s) => s.trim()).join('\n')
      const collator = new Intl.Collator('zh-CN', { numeric: true })
      return lines.sort((a, b) => (mode === 1 ? 1 : -1) * collator.compare(a, b)).join('\n')
    }
    case 'list': {
      const lines = input
        .split(/\r?\n/)
        .map((s) => s.trim())
        .filter(Boolean)
      if (!lines.length || (mode && lines.some((s) => !/^-?\d+(\.\d+)?$/.test(s))))
        throw Error('请检查每行的值')
      if (!mode && lines.some((s) => s.includes('\\'))) throw Error('含反斜杠的值请改用参数绑定')
      return 'IN (' + lines.map((s) => (mode ? s : "'" + s.replaceAll("'", "''") + "'")).join(', ') + ')'
    }
  }
}
