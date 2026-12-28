import type { Stage } from './environments'
export type Target = {
  id: string
  name: string
  stage: Stage
  base: string
  revision: number
  writable: boolean
}
export const methods = ['GET', 'POST', 'PUT', 'PATCH', 'DELETE'] as const
export type Method = (typeof methods)[number]
export function blankRequest(targetId = '') {
  return {
    targetId,
    method: 'GET' as Method,
    path: '/',
    query: '',
    headers: 'Accept: application/json',
    body: '',
  }
}
export type Draft = ReturnType<typeof blankRequest>
export type Favorite = { id: string; project: string; name: string; request: Draft }
export type ResponseData = {
  status: number
  elapsed: number
  bytes: number
  headers: Record<string, string>
  body: string
}
export type History = { draft: Draft; stage: Stage; time: number; status: number }
export function validFavorite(f: Favorite) {
  return (
    f &&
    [f.id, f.project, f.name, f.request?.targetId].every(
      (v) => typeof v === 'string' && !!v.trim() && v.length <= 100,
    ) &&
    methods.includes(f.request.method) &&
    [f.request.path, f.request.query, f.request.headers, f.request.body].every(
      (v) => typeof v === 'string',
    ) &&
    JSON.stringify(f).length <= 20000
  )
}
function pairs(input: string, separator: string) {
  return input
    .split(/\r?\n/)
    .filter((s) => s.trim())
    .map((line) => {
      const pos = line.indexOf(separator)
      if (pos <= 0 || !line.slice(0, pos).trim()) throw Error('每行使用 名称' + separator + '值 格式')
      return [line.slice(0, pos).trim(), line.slice(pos + 1).trim()] as const
    })
}
export function render(d: Draft, variables: string) {
  const vars = new Map(pairs(variables, '='))
  const expand = (input: string, encode = false) =>
    input.replace(/\{\{([a-zA-Z_]\w*)\}\}/g, (_, name) => {
      const value = vars.get(name)
      if (value === undefined) throw Error('缺少环境变量 ' + name)
      return encode ? encodeURIComponent(value) : value
    })
  let path = expand(d.path.trim(), true)
  if (!path.startsWith('/') || path.startsWith('//') || /[\s#\\]/.test(path))
    throw Error('请填写以 / 开头的相对路径，不含空格或 #')
  const params = new URLSearchParams()
  for (const [key, value] of pairs(d.query, '=')) params.append(expand(key), expand(value))
  if (params.size) path += (path.includes('?') ? '&' : '?') + params.toString()
  const headers: Record<string, string> = Object.create(null)
  for (const [key, v] of pairs(d.headers, ':')) {
    const name = key.toLowerCase()
    if (!/^[a-z0-9-]+$/.test(name) || Object.hasOwn(headers, name)) throw Error('请求头名称无效或重复')
    headers[name] = expand(v)
  }
  const body = d.method === 'GET' ? '' : expand(d.body)
  if (body && !headers['content-type']) headers['content-type'] = 'application/json'
  if (body && headers['content-type'].toLowerCase().includes('json')) {
    try {
      JSON.parse(body)
    } catch {
      throw Error('请求体不是有效 JSON，请检查变量或指定正确的 Content-Type')
    }
  }
  return { method: d.method, path, headers, body }
}
export function hasCredentials(d: Draft) {
  const text = [d.path, d.query, d.headers, d.body].join('\n').replace(/\{\{[A-Za-z_]\w*\}\}/g, '')
  return /(?:authorization|cookie|password|passwd|secret|token|api[_-]?key|access[_-]?key)["']?[ \t]*[:=][ \t]*(?:Bearer[ \t]*|Basic[ \t]*)?["']?[^"' \t\r\n&,}]+/i.test(
    text.replace(/(authorization[ \t]*:[ \t]*)(bearer|basic)[ \t]*$/gim, '$1'),
  )
}
export function curlFor(base: string, r: ReturnType<typeof render>) {
  const quote = (s: string) => "'" + s.replaceAll("'", "'\\''") + "'"
  const parts = ['curl', '-X', r.method, quote(base + r.path)]
  for (const [key, value] of Object.entries(r.headers)) parts.push('-H', quote(key + ': ' + value))
  if (r.body) parts.push('--data-raw', quote(r.body))
  return parts.join(' ')
}

// Tokenize a small POSIX cURL subset as data only. No shell or file access.
function words(input: string) {
  if (input.length > 300000) throw Error('命令过长')
  const args: string[] = []
  let word = '',
    quote = '',
    active = false
  function flush() {
    if (active) args.push(word)
    word = ''
    active = false
  }
  for (let i = 0; i < input.length; i++) {
    const c = input[i]
    if (!quote && /\s/.test(c)) {
      flush()
      continue
    }
    if (quote !== "'" && c === '\\') {
      const next = input[++i]
      if (next === undefined) throw Error('转义不完整')
      if (next === '\n') continue
      if (next === '\r' && input[i + 1] === '\n') {
        i++
        continue
      }
      if (quote === '"' && !['"', '\\', '$', String.fromCharCode(96)].includes(next)) word += '\\'
      word += next
    } else if (quote === c) quote = ''
    else if (!quote && (c === "'" || c === '"')) quote = c
    else {
      if ((!quote && /[|;&<>]/.test(c)) || (quote !== "'" && (c === '$' || c.charCodeAt(0) === 96)))
        throw Error('不支持 Shell 展开或组合命令')
      word += c
    }
    active = true
  }
  if (quote) throw Error('引号未闭合')
  flush()
  return args
}
export function importCurl(text: string, targets: Target[]) {
  const args = words(text.trim())
  if (args.shift() !== 'curl') throw Error('请粘贴以 curl 开头的命令')
  let url = '',
    method = '',
    body: string | undefined
  const headers: string[] = []
  for (let i = 0; i < args.length; i++) {
    const arg = args[i]
    function value() {
      if (++i >= args.length) throw Error('cURL 缺少参数')
      return args[i]
    }
    if (arg === '-X' || arg === '--request') method = value().toUpperCase()
    else if (arg === '-H' || arg === '--header') {
      const header = value()
      if (header.startsWith('@') || /[\r\n]/.test(header) || !header.includes(':'))
        throw Error('请求头无效')
      headers.push(header)
    } else if (['-d', '--data', '--data-raw', '--data-binary', '--json'].includes(arg)) {
      if (body !== undefined) throw Error('仅支持单个请求体')
      body = value()
      if (body.startsWith('@') && arg !== '--data-raw') throw Error('不读取本地文件')
      if (arg === '--json') headers.push('Content-Type: application/json')
    } else if (!url && (arg === '--url' || !arg.startsWith('-'))) url = arg === '--url' ? value() : arg
    else throw Error('存在未支持的参数或多个目标地址')
  }
  method ||= body === undefined ? 'GET' : 'POST'
  if (!methods.includes(method as Method) || (method === 'GET' && body !== undefined))
    throw Error('不支持此方法或 GET 请求体')
  const matches = targets
    .filter((t) => url === t.base || url.startsWith(t.base + '/') || url.startsWith(t.base + '?'))
    .sort((a, b) => b.base.length - a.base.length)
  if (!matches.length) throw Error('地址不匹配当前项目的授权服务')
  if (matches[0].base === matches[1]?.base) throw Error('多个环境使用同一地址，请手动选择环境填写请求')
  const t = matches[0],
    path = url.substring(t.base.length)
  if (body !== undefined && !headers.some((h) => /^content-type:/i.test(h)))
    headers.push('Content-Type: application/x-www-form-urlencoded')
  return {
    ...blankRequest(t.id),
    path: path.startsWith('/') ? path : '/' + path,
    method: method as Method,
    headers: headers.join('\n'),
    body: body || '',
  }
}
export function debugSession() {
  return { request: blankRequest(), variables: {} as Record<string, string>, history: [] as History[] }
}
