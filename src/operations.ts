export type Source = { id: string; kind: 'mysql' | 'redis'; label: string; prefix: string }
export type Result = {
  columns: string[]
  rows: (string | null)[][]
  elapsed: number
  truncated: boolean
}
export type Definition = { kind: string; name: string; attributes: Record<string, string | null> }
export type CacheValue = {
  type: string
  ttl: number
  size: number
  limited: boolean
  value: string | null
}
export const languages = { sql: 'SQL', sh: 'Shell', ps1: 'PowerShell', py: 'Python' }
export type Snippet = {
  id: string
  title: string
  language: keyof typeof languages
  body: string
  updated: number
}
export function validScripts(items: Snippet[]) {
  return (
    Array.isArray(items) &&
    items.length <= 100 &&
    items.every(
      (i) =>
        i &&
        typeof i.id === 'string' &&
        i.id.length <= 80 &&
        i.id.trim() &&
        typeof i.title === 'string' &&
        i.title.trim() &&
        i.title.length <= 80 &&
        typeof i.language === 'string' &&
        Object.hasOwn(languages, i.language) &&
        typeof i.body === 'string' &&
        i.body.trim() &&
        i.body.length <= 12000 &&
        Number.isSafeInteger(i.updated) &&
        i.updated > 0 &&
        i.updated <= 8640000000000000,
    ) &&
    new Set(items.map((i) => i.id)).size === items.length
  )
}
export function csv(data: Result) {
  const quote = (v: string | null) => {
    if (v === null) return 'NULL'
    const safe =
      /^[\s\u0000-\u001f]*[=+@\-＝＋＠－]/u.test(v) || /^\s*[\t\r\n]/.test(v) || /^\d{16,}$/.test(v)
        ? "'" + v
        : v
    return '"' + safe.replaceAll('"', '""') + '"'
  }
  return '\uFEFF' + [data.columns, ...data.rows].map((r) => r.map(quote).join(',')).join('\r\n')
}
export function download(text: string, name: string, mime = 'text/plain') {
  const link = document.createElement('a')
  link.download = name
  link.href = URL.createObjectURL(new Blob([text], { type: mime + ';charset=utf-8' }))
  link.click()
  setTimeout(() => URL.revokeObjectURL(link.href), 1000)
}
export function explain(data: Result) {
  const labels = data.columns.map((k) => k.toLowerCase())
  const read = (row: (string | null)[], field: string) => row[labels.indexOf(field)] || ''
  return data.rows.flatMap((row) => {
    const name = read(row, 'table') || '查询'
    const notes = []
    if (read(row, 'type') === 'ALL') notes.push('全表扫描，结合表规模检查过滤条件与索引')
    if (read(row, 'type') === 'index') notes.push('全索引扫描，检查扫描范围')
    if (/Using filesort/i.test(read(row, 'extra'))) notes.push('额外排序，核对排序字段与索引顺序')
    if (/Using temporary/i.test(read(row, 'extra'))) notes.push('使用临时表，检查分组与去重')
    if (!notes.length) return []
    return [
      name +
        ' · ' +
        (read(row, 'rows') ? '预计扫描 ' + read(row, 'rows') + ' 行 · ' : '') +
        notes.join('。'),
    ]
  })
}
export function diffTables(a: Definition[], b: Definition[]) {
  const index = (list: Definition[]) => new Map(list.map((d) => [d.kind + ':' + d.name, d]))
  const left = index(a),
    right = index(b)
  return [...new Set([...left.keys(), ...right.keys()])].map((key) => {
    const before = left.get(key),
      after = right.get(key)
    const attrs = before?.attributes || {},
      next = after?.attributes || {}
    const fields = [...new Set([...Object.keys(attrs), ...Object.keys(next)])].filter(
      (k) => attrs[k] !== next[k],
    )
    return {
      key,
      change: !before ? '新增' : !after ? '移除' : fields.length ? '变更' : '相同',
      fields,
      attrs,
      next,
    }
  })
}
export const labels: Record<string, string> = {
  ORDINAL_POSITION: '位置',
  COLUMN_TYPE: '类型',
  IS_NULLABLE: '可空',
  COLUMN_DEFAULT: '默认值',
  EXTRA: '额外属性',
  COLLATION_NAME: '排序规则',
  GENERATION_EXPRESSION: '生成表达式',
  COLUMN_COMMENT: '注释',
  SEQ_IN_INDEX: '索引位置',
  COLUMN_NAME: '列名',
  EXPRESSION: '表达式',
  NON_UNIQUE: '非唯一',
  INDEX_TYPE: '索引类型',
  SUB_PART: '前缀长度',
  COLLATION: '顺序',
  IS_VISIBLE: '可见',
}
