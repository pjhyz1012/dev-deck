import type { Build, Change } from './development'
import type { IncidentTarget } from './logs'
import type { Task } from './model'

export const modes = {
  chat: '自由提问',
  build: '构建分析',
  commits: '提交总结',
  daily: '工作日报',
}
export type Mode = keyof typeof modes
const prompts = {
  chat: '',
  build: '这次构建为什么异常？请指出证据和优先排查步骤。',
  commits: '总结这些提交的主要变更、影响范围和建议回归项。',
  daily: '根据以下记录起草我的工作日报，区分个人完成项与项目动态。',
}

export function draft(mode: Mode) {
  return {
    mode,
    question: prompts[mode],
    releaseId: '',
    incident: undefined as IncidentTarget | undefined,
    context: '',
    build: 0,
    logAdded: false,
    hint: '',
    error: '',
    busy: '',
    review: false,
    answer: '',
    edited: '',
    editing: false,
  }
}
export function newSession() {
  return { active: false, draft: draft('chat') }
}
export type Session = ReturnType<typeof newSession>

// Best effort only. Always show the exact outgoing text for manual review.
export function mask(text: string) {
  return text
    .replace(
      /-----BEGIN [\w ]*PRIVATE KEY-----[\s\S]*?(?:-----END [\w ]*PRIVATE KEY-----|$)/gi,
      '[私钥已隐藏]',
    )
    .replace(/(https?:\/\/)[^\s/]+@/gi, '$1[已隐藏]@')
    .replace(/((?:authorization|cookie|private-token|x-api-key)\s*:\s*)[^\r\n]+/gi, '$1[已隐藏]')
    .replace(
      /((?:password|passwd|pwd|secret|token|api[_-]?key|access[_-]?key)["']?\s*[:=]\s*)(?:"[^"\r\n]*"|'[^'\r\n]*'|[^\s&,;}]+)/gi,
      '$1[已隐藏]',
    )
    .replace(/\b(?:bearer\s+|sk-|glpat-)[\w.+/=-]+/gi, '[已隐藏]')
}
export function commitText(commits: Change[]) {
  return commits
    .slice(0, 15)
    .map((c) => c.number + ' · ' + c.author + ' · ' + c.title)
    .join('\n')
}
export function buildText(build: Build) {
  return (
    '#' +
    build.number +
    ' · ' +
    build.result +
    ' · ' +
    new Date(build.timestamp).toLocaleString('zh-CN') +
    ' · ' +
    Math.round(build.duration / 1000) +
    ' 秒'
  )
}
export function dailyText(
  tasks: Task[],
  commits: Change[],
  builds: Build[],
  project: string,
  now = new Date(),
) {
  const today = (time: string | number) => new Date(time).toDateString() === now.toDateString()
  const done = tasks.filter((t) => t.done && t.completedAt && today(t.completedAt)).map((t) => t.title)
  const pending = tasks
    .filter((t) => !t.done)
    .slice(0, 10)
    .map((t) => t.title)
  const changes = commitText(commits.filter((c) => today(c.date)))
  const jobs = builds.filter((b) => today(b.timestamp)).map(buildText)
  const lines = [
    done.length ? '今天完成的待办\n' + done.join('\n') : '',
    pending.length ? '未完成待办（计划参考，最多 10 项）\n' + pending.join('\n') : '',
    changes || jobs.length ? '项目动态 · ' + project : '',
    changes ? '今日提交\n' + changes : '',
    jobs.length ? '今日构建\n' + jobs.join('\n') : '',
  ].filter(Boolean)
  return lines.length ? [now.toLocaleDateString('zh-CN'), ...lines].join('\n\n') : ''
}
