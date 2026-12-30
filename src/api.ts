export const serverMode = import.meta.env.VITE_SERVER_MODE === 'true'
export const session = { username: '', token: '' }
export class ApiError extends Error {
  constructor(
    public status: number,
    message: string,
    public code = '',
  ) {
    super(message)
  }
}
const errors: Record<number, string> = {
  400: '请检查项目编号、任务路径或诊断映射格式',
  401: '登录已过期，请重新登录',
  403: '会话已变更，请刷新后重试',
  404: '找不到项目、构建或远端资源，请检查映射及访问权限',
  409: '名称重复或内容已在其他页面修改，请刷新后核对',
  413: '数据量超出限制，请精简内容或在源系统查看',
  424: '远端拒绝访问，请检查服务端凭证及授权范围',
  429: '请求过于频繁，请稍后再试',
  502: '远端服务响应异常，请检查地址及返回格式',
  503: '服务端未配置此集成',
  504: '远端服务响应超时',
}
export async function api<T = void>(
  path: string,
  method = 'GET',
  body?: unknown,
  timeout = 25000,
): Promise<T> {
  const form = body instanceof URLSearchParams
  const response = await fetch('/api/' + path, {
    method,
    cache: 'no-store',
    credentials: 'same-origin',
    redirect: 'error',
    headers: {
      'X-CSRF-TOKEN': session.token,
      ...(body && !form ? { 'Content-Type': 'application/json' } : {}),
    },
    body: form || body instanceof Blob ? body : JSON.stringify(body),
    signal: AbortSignal.timeout(timeout),
  }).catch((e) => {
    if (e?.name === 'TimeoutError') throw new ApiError(504, errors[504])
    throw new Error('连接失败，请检查网络和工作台服务')
  })
  if (!response.ok)
    throw new ApiError(
      response.status,
      errors[response.status] || '服务异常，请稍后重试',
      response.headers.get('X-DevDeck-Error') || '',
    )
  return response.status === 204 ? (undefined as T) : response.json()
}
export async function refreshSession() {
  Object.assign(session, await api<typeof session>('session'))
}
