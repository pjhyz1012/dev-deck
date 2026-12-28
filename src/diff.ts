// Preserve numeric tokens, including IDs larger than Number.MAX_SAFE_INTEGER.
// Tag strings and numbers separately so "12" remains distinct from 12.
function parse(text: string) {
  JSON.parse(text)
  return JSON.parse(
    text.replace(/"(?:\\.|[^"\\])*"|-?\d+(?:\.\d+)?(?:[eE][+-]?\d+)?/g, (part) =>
      part.startsWith('"') ? '"s' + part.slice(1) : '"n' + part + '"',
    ),
  )
}
function display(v: unknown): string {
  if (typeof v === 'string') return v.startsWith('n') ? v.substring(1) : JSON.stringify(v.substring(1))
  if (Array.isArray(v)) return '数组 (' + v.length + ')'
  if (v && typeof v === 'object') return '对象 (' + Object.keys(v).length + ')'
  return String(v)
}
export function differences(left: string, right: string, mode: 'json' | 'text' | 'auto' = 'auto') {
  const lines: string[] = []
  const limit = 200
  function add(path: string, x: unknown, y: unknown) {
    if (lines.length > limit) return
    const show = (v: unknown) => (v === undefined ? '（缺失）' : display(v).slice(0, 300))
    lines.push(path + '  ' + show(x) + ' → ' + show(y))
  }
  function walk(x: any, y: any, path: string, depth: number) {
    if (x === y || lines.length > limit) return
    if (depth > 120) throw Error('JSON 嵌套层级过深')
    if (
      x &&
      y &&
      typeof x === 'object' &&
      typeof y === 'object' &&
      Array.isArray(x) === Array.isArray(y)
    ) {
      const keys = new Set([...Object.keys(x), ...Object.keys(y)])
      for (const k of keys) {
        if (lines.length > limit) break
        const name = k.slice(1)
        const key = Array.isArray(x)
          ? '[' + k + ']'
          : /^[\w-]+$/.test(name)
            ? '.' + name
            : '[' + JSON.stringify(name) + ']'
        walk(
          Object.hasOwn(x, k) ? x[k] : undefined,
          Object.hasOwn(y, k) ? y[k] : undefined,
          path + key,
          depth + 1,
        )
      }
    } else add(path, x, y)
  }
  let json = mode !== 'text'
  if (json) {
    try {
      walk(parse(left), parse(right), '$', 0)
    } catch (e) {
      if (mode === 'json') throw e
      json = false
      lines.length = 0
    }
  }
  if (!json) {
    const a = left.split(/\r?\n/),
      b = right.split(/\r?\n/)
    for (let i = 0; i < Math.max(a.length, b.length) && lines.length <= limit; i++) {
      if (a[i] !== b[i])
        add(
          '第 ' + (i + 1) + ' 行',
          a[i] === undefined ? undefined : 's' + a[i],
          b[i] === undefined ? undefined : 's' + b[i],
        )
    }
  }
  if (!lines.length) return json ? 'JSON 内容一致' : '文本一致'
  return lines.slice(0, limit).join('\n') + (lines.length > limit ? '\n仅展示前 200 处差异' : '')
}
