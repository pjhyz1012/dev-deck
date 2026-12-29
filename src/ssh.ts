import { ApiError } from './api'

export interface Host {
  id: string
  revision: string
  name: string
  group: string
  host: string
  port: number
  username: string
  fingerprint: string
}
export function hostError(e: unknown) {
  if (e instanceof ApiError) {
    if (e.status === 400) return '请核对主机地址、端口、用户名和 SHA256 指纹。'
    if (e.status === 422) return '工作台服务器需要能将地址解析到内网，不能连接本机、回环或链路本地地址。'
    if (e.status === 502) return '未获取到 SSH 主机指纹，请核对端口、网络和服务器支持的密钥类型。'
    if (e.status === 429) return '请稍后重试。最多保存 100 台主机。'
  }
  return (e as Error).message
}
