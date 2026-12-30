import { mask } from './assistant.ts'
import { exception, parseLog, type LogEntry, type SourceLine, type Incident } from './logs.ts'
import { validRef, type Plan, type Comparison } from './releases.ts'
import { findings, ms, type TraceReport, type TraceSource } from './traces.ts'
import { delta, indicators, logStatus, perfStatus, releaseStatus, signal } from './traceContext.ts'
import type { Project, Change } from './development'
import type { ReviewEntry } from './reviews'

export type Input = {
  project: Project
  stage: string
  minutes: number
  trace: string
  symptom: string
  plans: Plan[]
  incidents: Incident[]
  sources: TraceSource[]
  git: boolean
}
type Request = <T>(path: string, method?: string, body?: unknown, timeout?: number) => Promise<T>
type Link = { origin: string; id: string }
type Section = { title: string; summary: string; lines: string[]; missing?: boolean; link?: Link }
type Case = Link & {
  notes: { title: string; cause: string; solution: string; verification: string } | null
}
export type Investigation = {
  project: string
  stage: string
  at: number
  basis: string
  trace: string
  symptom: string
  minutes: number
  sections: Section[]
  observations: string[]
  actions: string[]
  candidates: string[]
  signals: string[]
}

export const validTrace = (text: string) => /^[a-zA-Z0-9][a-zA-Z0-9._:-]{0,127}$/.test(text)
const clean = (s: string, max = 170) =>
  mask(s)
    .replace(/[\u0000-\u001f\u007f]/g, ' ')
    .trim()
    .slice(0, max)
const stamp = (n: number) => new Date(n).toLocaleString('zh-CN', { hour12: false })
const rules: [string, RegExp, string][] = [
  [
    '超时',
    /timed out|timeout|超时|\b504\b/i,
    '对照下游耗时、超时阈值和连接池等待时间，核对重试是否放大了延迟。',
  ],
  [
    '响应慢',
    /响应慢|卡顿|耗时过长|延迟升高|慢查询|slow query/i,
    '核对接口延迟分位数和慢查询，比较流量与正常时段的差异。',
  ],
  [
    '连接被拒绝',
    /connection[ _]refused|连接被拒绝|拒绝连接|连不上/i,
    '从实际调用节点确认目标服务的监听端口与可用实例，核对访问策略。',
  ],
  ['死锁', /deadlock|死锁/i, '核对同一时段的数据库死锁记录、事务顺序和锁持有时间。'],
  [
    '唯一键冲突',
    /duplicate[ _]key|duplicate entry|唯一键冲突|重复键/i,
    '检查冲突字段、重复投递和接口幂等处理。',
  ],
  [
    '内存不足',
    /out[ _]?of[ _]?memory|内存不足|内存溢出|\bOOM\b/i,
    '核对实例内存曲线、GC 暂停和容器重启记录。',
  ],
  [
    '域名解析失败',
    /unknownhostexception|域名解析失败|could not resolve host/i,
    '核对调用节点的 DNS 解析结果与服务发现记录。',
  ],
  [
    '证书异常',
    /sslhandshakeexception|pkix path|证书异常|证书过期/i,
    '核对证书有效期、访问主机名和应用信任链。',
  ],
  ['空指针', /nullpointerexception|空指针/i, '回看异常栈首个业务方法，核对输入数据和空值分支。'],
  [
    '鉴权异常',
    /\b40[13]\b|无权限|鉴权失败|unauthorized|forbidden/i,
    '核对受影响账号的权限范围、登录状态与网关策略。',
  ],
  [
    '服务不可用',
    /\b50[023]\b|服务不可用|bad gateway|service unavailable/i,
    '对照网关响应码、服务健康状态与可用实例数。',
  ],
]
const tags = (text: string) => rules.filter(([, r]) => r.test(text)).map(([label]) => label)
const unique = (v: string[]) => [...new Set(v.filter(Boolean))]
const absent = (title: string, summary: string): Section => ({
  title,
  summary,
  lines: [],
  missing: true,
})
function failure(e: unknown) {
  const status = (e as { status?: number })?.status
  if (status === 401) return '登录已过期'
  if (status === 403) return '当前环境未授权'
  if (status === 404) return '没有找到匹配记录'
  if (status === 409) return '配置有变动，请刷新重试'
  if (status === 504) return '查询超时'
  return '读取失败，请检查连接与授权'
}

// Do not transmit a free-form symptom to Loki or search other environments.
async function logs(q: Input, request: Request) {
  const path = 'projects/' + encodeURIComponent(q.project.id) + '/logs'
  const stages = await request<string[]>(path)
  if (!stages.includes(q.stage)) return undefined
  const data = await request<{ lines: SourceLine[]; limited: boolean }>(path, 'POST', {
    stage: q.stage,
    minutes: q.minutes,
    keyword: q.trace,
  })
  return { rows: data.lines.map((r) => parseLog(r.text, r.service, r.nanos)), limited: data.limited }
}
export function matchLogs(rows: LogEntry[], trace: string, description: string) {
  if (trace) return rows.filter((r) => r.trace === trace)
  const wanted = tags(description)
  const keywords = unique(description.match(/[a-z0-9_./-]{3,}|[\u4e00-\u9fff]{2,}/gi) || []).filter(
    (v) => !['error', 'warn', 'trace', 'exception', '出现', '报错', '服务'].includes(v.toLowerCase()),
  )
  return rows.filter((r) => {
    const text = r.service + ' ' + r.message
    return wanted.length
      ? tags(text).some((t) => wanted.includes(t))
      : keywords.some((k) => text.toLowerCase().includes(k.toLowerCase()))
  })
}

type Release = { status: string; at: number; from: string; to: string; build: string }
export function releaseAt(q: Input, at: number, end: number): Release | undefined {
  const found: Release[] = []
  for (const plan of q.plans) {
    if (plan.stage !== q.stage) continue
    const t = plan.targets.find((t) => t.project === q.project.id)
    if (!t) continue
    for (const e of plan.history) {
      if (
        e.project !== t.project ||
        e.at > end ||
        !['active', 'failed', 'done', 'reverted'].includes(e.state)
      )
        continue
      found.push({
        status: e.at >= at ? 'OVERLAP' : e.state,
        at: e.at,
        from: t.from,
        to: t.to,
        build: t.build,
      })
    }
  }
  found.sort((a, b) => b.at - a.at)
  if (!found.length) return
  return found[0].at === found[1]?.at
    ? { status: 'AMBIGUOUS', at: found[0].at, from: '', to: '', build: '' }
    : found[0]
}

async function codeChanges(
  q: Input,
  release: Release | undefined,
  at: number,
  request: Request,
): Promise<Section> {
  const title = '代码变更'
  const prefix = 'projects/' + encodeURIComponent(q.project.id) + '/'
  let reason = '未配置 GitLab'
  if (q.git && q.project.gitlabId) {
    try {
      if (
        release?.status === 'done' &&
        validRef(release.from) &&
        validRef(release.to) &&
        release.from !== release.to
      ) {
        const target = q.plans
          .filter(
            (p) =>
              p.stage === q.stage &&
              p.history.some(
                (e) => e.project === q.project.id && e.at === release.at && e.state === 'done',
              ),
          )
          .flatMap((p) => p.targets)
          .find(
            (t) =>
              t.project === q.project.id &&
              t.from === release.from &&
              t.to === release.to &&
              t.revision === q.project.revision,
          )
        if (!target) reason = '当前项目配置与发布记录不一致，已跳过版本比较'
        else {
          const params = new URLSearchParams({
            revision: String(target.revision),
            from: target.from,
            to: target.to,
          })
          const c = await request<Comparison>(prefix + 'release/compare?' + params)
          return {
            title,
            summary: 'GitLab 版本对比 · ' + c.commitCount + ' 次提交 · ' + c.fileCount + ' 个文件',
            lines: [
              ...c.commits.slice(0, 4),
              ...c.files.slice(0, 5),
              ...(c.partial || c.fileCount > 5 || c.commitCount > 4
                ? ['仅展示部分差异，请在 GitLab 核对完整变更。']
                : []),
            ].map((v) => clean(v)),
          }
        }
      } else {
        const recent = await request<Change[]>(prefix + 'git/commits')
        const selected = recent
          .filter((c) => Date.parse(c.date) <= at && Date.parse(c.date) >= at - 7 * 86400000)
          .slice(0, 5)
        if (selected.length)
          return {
            title,
            summary: '近期提交 · 未核实是否已部署',
            lines: selected.map((c) =>
              clean(stamp(Date.parse(c.date)) + ' · ' + c.number + ' · ' + c.title),
            ),
          }
        reason = '最近提交中没有事发前 7 天的记录'
      }
    } catch (e) {
      reason = 'GitLab ' + failure(e)
    }
  }
  try {
    const reviews = await request<ReviewEntry[]>('reviews?offset=0')
    const related = reviews
      .filter(
        (r) =>
          r.kind !== 'patch' && r.project === q.project.name && r.at <= at && r.at >= at - 7 * 86400000,
      )
      .slice(0, 3)
    if (related.length)
      return {
        title,
        summary: reason + '，仅列出同名项目的历史审查，部署情况未知',
        missing: true,
        lines: related.map((r) =>
          clean(stamp(r.at) + ' · ' + r.ref + ' · ' + r.title + ' · ' + r.findings + ' 条发现'),
        ),
        link: { origin: 'review', id: related[0].id },
      }
  } catch {
    reason += '，历史审查不可用'
  }
  return absent(title, reason + '，没有可参考的历史审查')
}

async function cases(
  q: Input,
  trace: string,
  report: TraceReport | undefined,
  terms: string[],
  request: Request,
): Promise<Section> {
  const title = '历史故障案例'
  const words = unique([
    ...terms,
    ...(!terms.length && q.symptom ? [clean(q.symptom, 60)] : []),
    ...(trace.length >= 6 ? [trace] : []),
  ]).slice(0, 3)
  const queries = words.map(
    async (keyword) =>
      (
        await request<{ items: Case[] }>('center/search', 'POST', {
          keyword,
          origin: '',
          days: 0,
          cases: true,
          attention: false,
          page: 1,
        })
      ).items,
  )
  if (report)
    queries.unshift(
      request<{ item: Case }[]>('center/trace/' + encodeURIComponent(report.entry.id) + '/similar').then(
        (rows) => rows.map((r) => r.item),
      ),
    )
  const results = await Promise.allSettled(queries)
  const seen = new Set<string>(),
    lines: string[] = []
  for (const res of results) {
    if (res.status !== 'fulfilled') continue
    for (const c of res.value) {
      const id = c.origin + '/' + c.id
      if (!c.notes || seen.has(id) || seen.size >= 3) continue
      seen.add(id)
      const n = c.notes
      lines.push(
        clean(n.title) +
          ' · 原因 ' +
          clean(n.cause) +
          ' · 处理 ' +
          clean(n.solution) +
          ' · 验证 ' +
          clean(n.verification),
      )
    }
  }
  const records = q.incidents
    .filter(
      (i) =>
        i.resolved &&
        i.project === q.project.id &&
        i.stage === q.stage &&
        ((trace && trace === i.trace) ||
          words.some((w) => w !== trace && (i.title + i.cause).includes(w))),
    )
    .sort((a, b) => b.updated - a.updated)
    .slice(0, 2)
  for (const i of records) lines.push('同环境记录 · ' + clean(i.title) + ' · 处理 ' + clean(i.solution))
  const failed = results.some((r) => r.status === 'rejected')
  return {
    title,
    missing: failed,
    summary:
      (lines.length
        ? lines.length + ' 条参考经验 · 案例库跨项目匹配，需核实适用性'
        : '暂无匹配的处理经验') + (failed ? ' · 部分案例未能读取' : ''),
    lines,
  }
}

export async function investigate(
  q: Input,
  request: Request,
  progress: (s: string) => void = () => {},
  now = Date.now(),
): Promise<Investigation> {
  if (
    !q.project.id ||
    !q.stage ||
    ![15, 60, 360, 1440].includes(q.minutes) ||
    (q.trace ? !validTrace(q.trace) : !q.symptom.trim() || q.symptom.length > 500)
  )
    throw Error('请核对项目、环境和排查内容')
  const matching = q.sources.filter(
    (s) => s.projectId === q.project.id && s.environment.toUpperCase() === q.stage.toUpperCase(),
  )
  const source = matching.length === 1 ? matching[0] : undefined
  let trace = q.trace,
    report: TraceReport | undefined
  let traceInfo = absent(
    '调用链路',
    matching.length > 1
      ? '存在同名环境，无法确定连接'
      : !source
        ? '当前项目和环境未配置 SkyWalking'
        : '未识别到唯一的 Trace ID',
  )
  let logInfo = absent('应用日志', '当前环境未配置 Loki')
  let matched: LogEntry[] = [],
    candidates: string[] = []
  async function getTrace(id: string) {
    if (!source || !validTrace(id)) return
    try {
      const data = await request<TraceReport>(
        'traces/query',
        'POST',
        { sourceId: source.id, revision: source.revision, traceId: id, logs: true, baselineDays: 1 },
        42000,
      )
      if (data.entry.traceId !== id) throw Error()
      report = data
    } catch (e) {
      traceInfo = absent('调用链路', 'SkyWalking ' + failure(e))
    }
  }
  progress('正在读取项目日志和链路…')
  if (!trace) {
    const named = parseLog(q.symptom).trace
    if (validTrace(named)) trace = named
  }
  const lookup = getTrace(trace)
  try {
    const sample = await logs({ ...q, trace }, request)
    if (sample) {
      matched = matchLogs(sample.rows, trace, q.symptom)
      if (!trace) {
        const ids = unique(matched.map((r) => r.trace).filter(validTrace))
        if (ids.length === 1) {
          trace = ids[0]
          matched = matched.filter((r) => r.trace === trace)
          progress('正在查询匹配日志中的唯一链路…')
          await getTrace(trace)
        } else if (ids.length > 1) candidates = ids.slice(0, 5)
      }
      logInfo = {
        title: '应用日志',
        summary:
          'Loki · 匹配 ' +
          matched.length +
          ' 条 · ' +
          matched.filter((r) => r.level === 'ERROR').length +
          ' 条错误' +
          (sample.limited ? ' · 仅检查最近 500 条' : ''),
        lines: matched
          .slice(0, 5)
          .map((r) =>
            [
              r.time,
              clean(r.service),
              r.level,
              ...tags(r.message),
              exception(r.message).root.match(/\b[A-Za-z][A-Za-z0-9_$]{0,70}(?:Exception|Error)\b/)?.[0],
            ]
              .filter(Boolean)
              .join(' · '),
          ),
      }
    }
  } catch (e) {
    logInfo = absent('应用日志', 'Loki ' + failure(e))
  }
  await lookup
  return finish(q, trace, report, matched, candidates, traceInfo, logInfo, request, progress, now)
}

async function finish(
  q: Input,
  trace: string,
  report: TraceReport | undefined,
  matched: LogEntry[],
  candidates: string[],
  traceInfo: Section,
  logInfo: Section,
  request: Request,
  progress: (s: string) => void,
  now: number,
) {
  const observations: string[] = [],
    actions: string[] = []
  const summary = report?.summary,
    context = summary?.context
  const at = summary?.start || Number(matched[0]?.order.slice(0, 13)) || now
  const basis = summary?.start ? '链路开始' : matched[0]?.order ? '最近匹配日志' : '排查时间'
  const release = context?.release || releaseAt(q, at, at + (summary?.elapsed || 0))
  const loki = unique(matched.flatMap((r) => tags(r.message)))
  const sky = unique(context?.logs.events.flatMap((e) => tags(signal(e))) || [])
  const signals = unique([...loki, ...sky])
  const common = loki.filter((t) => sky.includes(t))
  if (report && summary) {
    const { focus, slow, notes } = findings(report)
    traceInfo = {
      title: '调用链路',
      summary: summary.spans.length + ' 个节点 · ' + summary.errors + ' 个异常 · ' + ms(summary.elapsed),
      lines: [...notes, ...summary.warnings].map((v) => clean(v)),
      link: { origin: 'trace', id: report.entry.id },
    }
    if (focus)
      observations.push(
        '异常节点 #' + focus.no + ' · ' + clean(focus.service) + ' · ' + clean(focus.operation),
      )
    if (slow && slow.duration)
      observations.push(
        '耗时较长的节点 #' + slow.no + ' · ' + clean(slow.service) + ' · ' + ms(slow.duration),
      )
    if (notes.length) actions.push(notes.at(-1)!)
    if (context) {
      const { performance: p, logs: l } = context
      traceInfo.lines.push('接口基线 · ' + perfStatus[p.status])
      for (const m of p.metrics.filter((m) => m.elevated))
        observations.push('对比前一天同期，' + indicators[m.key] + ' ' + delta(m))
      logInfo.lines.unshift(
        'SkyWalking · ' + logStatus[l.status],
        ...l.events.slice(0, 5).map((e) => '邻近节点 #' + e.node + ' · ' + signal(e)),
      )
      if (l.status === 'OK' || l.status === 'EMPTY') logInfo.missing = false
      if (l.status === 'FAILED' || l.status === 'PARTIAL') logInfo.missing = true
    }
  }
  if (common.length) observations.push('Loki 与 SkyWalking 共同线索 · ' + common.join('、'))
  const other = signals.filter((t) => !common.includes(t))
  if (other.length) observations.push('日志线索 · ' + other.join('、'))
  if (
    context?.logs.events.some(
      (e) =>
        /SQLTimeoutException/i.test(e.exception || '') ||
        (summary?.spans.some((s) => s.no === e.node && s.layer === 'Database') &&
          e.signal === 'TIMEOUT'),
    )
  )
    actions.unshift('数据库调用附近出现超时。先核对慢查询、锁等待与连接池排队，再检查上游超时设置。')
  if (matched.length && !trace && matched.some((r) => r.level === 'ERROR'))
    observations.push('匹配到错误日志，尚未确定具体请求。')
  if (candidates.length) actions.unshift('现象匹配多条链路，请先选择具体 Trace ID 缩小范围。')
  const terms = unique([...signals, ...tags(q.symptom)])
  for (const [name, , tip] of rules) if (terms.includes(name)) actions.push(tip)
  const releaseInfo: Section = {
    title: '发布记录',
    summary: releaseStatus[release?.status || 'NONE'] || '版本未知',
    lines: [],
    missing: !release || ['NONE', 'FAILED'].includes(release.status),
  }
  if (release?.at) {
    releaseInfo.lines.push(
      stamp(release.at) +
        ' · ' +
        clean([release.from, release.to].filter(Boolean).join(' → ')) +
        (release.build ? ' · 构建 #' + release.build : ''),
    )
    if (release.status === 'done' && at - release.at <= 86400000)
      actions.push('24 小时内有发布记录。请对照发布前后的同一接口指标，核实受影响实例版本。')
    if (release.status !== 'done') actions.push('发布状态无法确认运行版本，先核实具体实例和部署记录。')
  }
  if (!observations.length) observations.push('尚未提取到明确的异常证据，暂时无法判断原因。')
  if (!actions.length) actions.push('确认故障时间和项目环境，补充准确 Trace ID 或调整日志范围后复查。')
  progress('正在核对发布记录、代码变更和历史案例…')
  const [code, history] = await Promise.all([
    codeChanges(q, release, at, request),
    cases(q, trace, report, terms, request),
  ])
  const sections = [traceInfo, logInfo, releaseInfo, code, history]
  return {
    project: clean(q.project.name),
    stage: q.stage,
    at,
    basis,
    trace,
    symptom: clean(q.symptom, 500),
    minutes: q.minutes,
    sections,
    observations,
    actions: unique(actions),
    candidates,
    signals,
  } satisfies Investigation
}

export function markdown(r: Investigation) {
  return mask(
    [
      '# 综合排查报告',
      r.project +
        ' · ' +
        r.stage +
        ' · ' +
        r.basis +
        ' ' +
        stamp(r.at) +
        ' · Loki 最近 ' +
        r.minutes +
        ' 分钟',
      r.trace ? 'Trace ID · ' + r.trace : '',
      r.symptom ? '故障描述 · ' + r.symptom : '',
      '## 关键观察',
      ...r.observations,
      '## 建议核查',
      ...r.actions,
      '以下记录只提供排查线索，时间相近或历史案例相似均不能证明因果。',
      ...r.sections.flatMap((s) => ['## ' + s.title, s.summary, ...s.lines.map((v) => '    ' + v)]),
    ]
      .filter(Boolean)
      .join('\n\n'),
  ).slice(0, 50000)
}

// Only predefined observations go into the optional AI draft. Details remain in the workbench.
export function modelDraft(r: Investigation) {
  return [
    '故障排查，请区分观测和假设。',
    '日志线索 · ' + (r.signals.join('、') || '未提取到'),
    ...r.observations.filter((s) => s.startsWith('对比前一天同期') || s.startsWith('Loki 与')),
    ...r.sections.map((s) => s.title + ' · ' + s.summary),
    ...r.actions,
  ].join('\n')
}
