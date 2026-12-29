import { ApiError } from './api'
export interface Settings {
  url: string
  username: string
  revision: string
  online: boolean
  ready: boolean
  locked: boolean
}
export interface Grant {
  id: string
  path: string
  at: number
}
export interface Overview {
  settings: Settings
  grants: Grant[]
}
export interface Job {
  path: string
  kind: 'FOLDER' | 'JOB' | 'DISABLED' | 'OTHER'
  color: string
}
export interface Field {
  name: string
  type: 'STRING' | 'CHOICE' | 'BOOLEAN'
  initial: string
  choices: string[]
}
export interface Run {
  id: string
  owner: string
  connection: string
  path: string
  state: string
  queue: number
  number: number
  at: number
}
export function reason(e: unknown) {
  const messages: Record<number, string> = {
    400: '请核对 Jenkins 地址、账号、Token 和构建参数。更换地址或账号需重新输入 Token。',
    403: '没有构建授权或会话已过期，请刷新后核对。',
    404: '找不到任务或队列，请检查路径和 Jenkins 账号的读取权限。',
    409: '配置已变更，请刷新并重新确认。',
    422: '仅支持可构建的具体任务。请核对任务状态及工作台到内网地址的解析。',
    424: 'Jenkins 拒绝访问，请检查账号、API Token 和读取权限。',
    501: '任务包含不支持或敏感的参数，请直接前往 Jenkins 操作。',
    502: 'Jenkins 返回异常，请核对服务地址、证书、网络和反向代理。',
    503: '请先配置 Jenkins 连接。',
  }
  return (e instanceof ApiError && messages[e.status]) || (e as Error).message
}
