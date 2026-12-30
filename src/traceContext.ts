export type LogEvent = {
  node: number
  offset: number
  level: string
  signal: string | null
  exception: string | null
}
export type Metric = {
  key: 'calls' | 'error' | 'p95' | 'p99'
  pairs: number
  current: number | null
  baseline: number | null
  elevated: boolean
}
export type TraceContext = {
  logs: { status: string; queried: number; services: number; events: LogEvent[] }
  performance: {
    status: string
    node: number
    end: number
    baselineEnd: number
    metrics: Metric[]
    partial: boolean
  }
  release: { status: string; at: number; from: string; to: string; build: string }
}
export const indicators = { calls: '请求量', error: '错误率', p95: 'P95 峰值', p99: 'P99 峰值' }
const names: Record<string, string> = {
  CONNECTION_REFUSED: '连接被拒绝',
  TIMEOUT: '超时',
  DEADLOCK: '死锁',
  DUPLICATE_KEY: '唯一键冲突',
  OUT_OF_MEMORY: '内存不足',
}
export function signal(e: LogEvent) {
  return [e.level === 'UNKNOWN' ? '' : e.level, e.signal ? names[e.signal] : '', e.exception]
    .filter(Boolean)
    .join(' · ')
}
export function relative(offset: number) {
  const n = Math.abs(offset)
  const time =
    n < 1000
      ? n + ' ms'
      : n < 60000
        ? +(n / 1000).toFixed(2) + ' 秒'
        : n < 3600000
          ? Math.floor(n / 60000) + ' 分钟'
          : n < 86400000
            ? Math.floor(n / 3600000) + ' 小时'
            : Math.floor(n / 86400000) + ' 天'
  return offset === 0 ? '请求开始时' : '请求' + (offset < 0 ? '前' : '后') + time
}
export function metricValue(m: Metric, value: number | null) {
  return value === null
    ? '—'
    : m.key === 'error'
      ? value.toFixed(2) + '%'
      : m.key === 'calls'
        ? String(value)
        : value + ' ms'
}
export function delta(m: Metric) {
  if (m.current === null || m.baseline === null) return '样本不足'
  const d = m.current - m.baseline
  if (m.key === 'error') return (d > 0 ? '+' : '') + d.toFixed(2) + ' 个百分点'
  if (!m.baseline) return d === 0 ? '持平' : '基线为 0'
  return (d > 0 ? '+' : '') + ((100 * d) / m.baseline).toFixed(1) + '%'
}
export const logStatus: Record<string, string> = {
  OFF: '未请求应用日志',
  NO_INSTANCE: '缺少实例标识，无法核对日志来源',
  FAILED: '日志查询失败，请核对采集配置与权限',
  PARTIAL: '仅覆盖部分服务、实例或日志',
  EMPTY: '匹配范围内未检出告警及异常',
  OK: '已匹配异常线索',
}
export const perfStatus: Record<string, string> = {
  OFF: '未请求指标',
  NO_ENDPOINT: '缺少可查询的入口，或路径含查询参数',
  NO_TIMING: '入口时间不完整',
  OPEN: '入口所在分钟尚未结束，稍后可重新查询',
  FAILED: '无法读取接口指标，请检查 OAP 指标配置和权限',
  MISSING: '两个时段没有配对的流量数据',
  SPARSE: '有效分钟不足，暂不判定',
  LOW: '请求量不足，暂不判定',
  UNBALANCED: '两段请求量相差超过两倍，暂不判定',
  ELEVATED: '有指标升高',
  PARTIAL: '部分指标样本不足',
  STABLE: '未达到升高阈值',
}
export const releaseStatus: Record<string, string> = {
  NONE: '同一项目和环境下没有匹配的发布记录',
  IMPORT: '导入文件不关联工作台发布记录',
  FAILED: '工作台发布记录读取失败',
  done: '已登记发布成功',
  reverted: '已登记回滚，请核对回滚后的实际版本',
  active: '请求发生时正在发布，版本未确定',
  failed: '最近一次发布失败，版本未确定',
  OVERLAP: '调用期间有发布状态变化，版本未确定',
  AMBIGUOUS: '同一时刻存在多条发布记录，版本未确定',
}
export function releaseHint({ performance: p, release: r }: TraceContext) {
  if (r.status !== 'done' || !p.end || !p.metrics.length) return ''
  if (r.at >= p.end - 900000) return '本次统计窗口内发生发布，指标可能包含多个版本。请缩小范围核实。'
  if (r.at < p.baselineEnd - 900000) return '这次发布早于两个统计窗口，请同时检查依赖和流量变化。'
  if (r.at < p.baselineEnd) return '基线窗口内发生发布，基线可能混合了不同版本。'
  if (p.status === 'ELEVATED')
    return '发布发生在两段统计窗口之间，且有指标升高。建议核对该版本的接口变更和下游依赖。'
  return '发布发生在两段统计窗口之间。'
}
export function contextText(c: TraceContext, start: number, anonymous: boolean) {
  const { logs, performance: p, release: r } = c
  return [
    '应用日志 · ' + logStatus[logs.status],
    ...logs.events.map((e) => '邻近节点 #' + e.node + ' · ' + relative(e.offset) + ' · ' + signal(e)),
    '接口基线 · ' +
      perfStatus[p.status] +
      (p.end
        ? ' · 入口 #' + p.node + ' · 15 分钟对比 ' + (p.end - p.baselineEnd) / 86400000 + ' 天前同期'
        : ''),
    ...p.metrics.map(
      (m) =>
        indicators[m.key] +
        ' · ' +
        m.pairs +
        ' 分钟 · 本次 ' +
        metricValue(m, m.current) +
        ' · 基线 ' +
        metricValue(m, m.baseline) +
        ' · ' +
        delta(m),
    ),
    '发布记录 · ' + releaseStatus[r.status] + (r.at ? ' · ' + relative(r.at - start) : ''),
    releaseHint(c),
    !anonymous && r.to ? '计划 ' + r.from + ' → ' + r.to + (r.build ? ' · 构建 #' + r.build : '') : '',
    '时间邻近仅供排查，不能据此判定部署版本或故障原因。',
  ].filter(Boolean)
}
