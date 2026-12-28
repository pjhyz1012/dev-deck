import type { Build } from './development'
import { mask, buildText } from './assistant.ts'

export type DiffFile = {
  path: string
  from: string
  action: string
  added: number
  removed: number
  incomplete: boolean
  signals?: string[]
}
export type Diff = { files: DiffFile[]; limited: boolean }
export function summarize(diff: Diff) {
  const files = diff.files
  const matches = (re: RegExp) => files.some((f) => re.test(f.path) || re.test(f.from))
  const checks: string[] = [...new Set(files.flatMap((f) => f.signals || []))]
  if (matches(/\.sql$|\/migrations?\//i))
    checks.push('涉及数据库变更，核对执行顺序、存量数据和回滚方案。')
  if (matches(/(\.ya?ml|\.properties|\.env|\.toml|\.conf)$|dockerfile|jenkinsfile/i))
    checks.push('涉及环境或构建配置，核对目标环境、参数与发布顺序。')
  if (matches(/(package(-lock)?\.json|pom\.xml|go\.mod|requirements\.txt|\.gradle|\.lock)$/i))
    checks.push('涉及依赖，核对版本兼容性与可重复构建。')
  if (matches(/(controller|router|openapi|dto|\.proto)/i))
    checks.push('涉及接口定义，检查旧客户端兼容性和异常响应。')
  if (files.some((f) => f.action === '删除' || f.action === '重命名'))
    checks.push('有文件移除或改名，检查调用方与引用路径。')
  if (files.length && !matches(/(?:^|\/)(__tests__|tests?|spec)\/|(?:test|spec)\.[^.]+$/i))
    checks.push('本页未发现测试文件变更，请确认已有用例覆盖范围。')
  return {
    checks,
    added: files.reduce((s, f) => s + f.added, 0),
    removed: files.reduce((s, f) => s + f.removed, 0),
  }
}
export function changeContext(label: string, diff: Diff) {
  const { checks, added, removed } = summarize(diff)
  return [
    label,
    '仅含文件路径、可见行数和规则提示，不包含代码正文，清单可能不完整。',
    diff.files.length + ' 个文件 · +' + added + ' / -' + removed,
    ...checks,
    ...diff.files.map(
      (f) =>
        f.action +
        ' · ' +
        (f.from ? f.from + ' → ' : '') +
        f.path +
        (f.signals?.length ? ' · ' + f.signals.join('；') : '') +
        (f.incomplete ? ' · 统计不完整' : ' · +' + f.added + ' / -' + f.removed),
    ),
  ].join('\n')
}

export function trend(builds: Build[]) {
  const rows = builds
    .filter((b) => ['SUCCESS', 'FAILURE', 'UNSTABLE'].includes(b.result))
    .sort((a, b) => b.number - a.number)
  const failed = rows.filter((b) => b.result === 'FAILURE').length
  const unstable = rows.filter((b) => b.result === 'UNSTABLE').length
  const firstGood = rows.findIndex((b) => b.result === 'SUCCESS')
  const durations = rows.filter((b) => b.duration > 0).map((b) => b.duration)
  return {
    rows,
    failed,
    unstable,
    streak: firstGood === -1 ? rows.length : firstGood,
    average: durations.length ? Math.round(durations.reduce((a, b) => a + b, 0) / durations.length) : 0,
    max: Math.max(1, ...durations),
  }
}
export function faultContext(
  project: string,
  build: Build,
  rows: Build[],
  text: string,
  report = false,
) {
  const prior = trend(rows.filter((b) => b.number < build.number)).rows
  const good = prior.find((b) => b.result === 'SUCCESS')
  const safe = mask(text)
  const lines = safe.split(/\r?\n/)
  const clues = lines.filter((l) =>
    /error|exception|caused by|fatal|fail(?:ed|ure)|timeout|denied|失败|异常|超时/i.test(l),
  )
  const focus = clues.length ? [...new Set([...clues.slice(0, 4), ...clues.slice(-8)])] : []
  return [
    project + ' · ' + buildText(build),
    good ? '样本中上一次成功构建 ' + buildText(good) : '当前样本内未找到更早的成功构建',
    '更早的最近五次有效结果 ' +
      (prior
        .slice(0, 5)
        .map((b) => '#' + b.number + ' ' + b.result)
        .join('，') || '暂无'),
    report ? 'DevAgent 报告片段（待核实）' : '已加载日志片段（可能不完整）',
    focus.length && !report
      ? '错误线索\n' + focus.map((l) => l.slice(0, 280)).join('\n') + '\n日志尾部'
      : '',
    safe.slice(report ? -6000 : -2400),
  ]
    .filter(Boolean)
    .join('\n')
}
