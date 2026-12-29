import { validPlans, type Plan } from './releases.ts'
import { validLibrary, type Article } from './knowledge.ts'
import { validIncident, type Incident } from './logs.ts'
import { validScripts, type Snippet } from './operations.ts'
import { validFavorite, type Favorite } from './request.ts'
export const environments = ['默认', 'DEV', 'TEST', 'UAT', 'PROD'] as const
export type Env = (typeof environments)[number]
export const panels = {
  apps: '常用应用',
  tasks: '我的待办',
  tools: '常用工具',
  note: '随手记',
  history: '最近使用',
}
export type Panel = keyof typeof panels
export const widgets = { ...panels, activity: '研发动态' }
export type Widget = keyof typeof widgets
export const shortcuts = {
  add: '添加应用',
  search: '快捷命令',
  assistant: '工作助手',
  tasks: '我的待办',
  note: '随手记',
  knowledge: '知识库',
  logs: '日志中心',
  inbox: '消息中心',
  ops: '数据与运维',
  ssh: 'SSH 终端',
  diagnostics: 'AI 研发中心',
  jenkins: 'Jenkins 构建',
  reports: '工作报告',
  projects: '开发中心',
  debug: 'API 调试',
  releases: '发布管理',
  environments: '环境管理',
}
export type Quick = keyof typeof shortcuts
export function availableQuick(key: Quick, server: boolean) {
  return (
    server ||
    ![
      'reports',
      'projects',
      'debug',
      'releases',
      'environments',
      'ssh',
      'jenkins',
      'diagnostics',
    ].includes(key)
  )
}
export const themes = { auto: '跟随系统', light: '浅色', dark: '深色' }
export const brands = [
  'GitLab',
  'Jenkins',
  'Jira',
  'Confluence',
  'Grafana',
  'Kibana',
  'Docker',
  'SonarQube',
  'Postman',
  'Swagger',
]

export interface Shortcut {
  id: string
  name: string
  group: string
  icon: string
  pinned: boolean
  urls: Partial<Record<Env, string>>
}
export interface Task {
  id: string
  title: string
  done: boolean
  completedAt?: number
  dueAt?: number
  reminder?: 'read' | 'archive'
  incidentId?: string
}
export function linkTask(workspace: Workspace, item: Incident) {
  if (workspace.tasks.some((t) => t.incidentId === item.id)) return false
  workspace.tasks.unshift({
    id: uid(),
    title: '验证 ' + item.stage + ' · ' + item.title,
    done: false,
    incidentId: item.id,
  })
  return true
}
export function removeIncident(workspace: Workspace, id: string) {
  for (const task of workspace.tasks) if (task.incidentId === id) delete task.incidentId
  workspace.incidents = workspace.incidents?.filter((r) => r.id !== id)
}
export function toggleTask(task: Task, now = Date.now()) {
  task.done = !task.done
  if (task.done) task.completedAt = now
  else delete task.completedAt
}
export interface Workspace {
  version: 1
  name: string
  theme: keyof typeof themes
  apps: Shortcut[]
  tasks: Task[]
  note: string
  layout: Panel[]
  hidden: Panel[]
  releases?: Plan[]
  knowledge?: Article[]
  incidents?: Incident[]
  scripts?: Snippet[]
  requests?: Favorite[]
  hideActivity?: boolean
  activityAt?: number
  wide?: Widget[]
  quick?: Quick[]
  recent: string[]
  pins: string[]
}
export function initial(): Workspace {
  return {
    version: 1,
    name: '开发者',
    theme: 'auto',
    apps: brands.slice(0, 8).map((name, i) => ({
      id: 'app-' + i,
      name,
      group: [
        '研发平台',
        '研发平台',
        '协作办公',
        '协作办公',
        '监控运维',
        '监控运维',
        '监控运维',
        '研发平台',
      ][i],
      pinned: true,
      icon: name,
      urls: {},
    })),
    tasks: ['配置常用应用的内网地址', '试试快捷键 Ctrl / ⌘ + K', '自定义工作台布局'].map((title, i) => ({
      id: 'task-' + i,
      title,
      done: false,
    })),
    note: '',
    layout: Object.keys(panels) as Panel[],
    hidden: [],
    recent: [],
    pins: ['json', 'time', 'sql', 'base64', 'url', 'uuid'],
  }
}

export function uid() {
  const bytes = crypto.getRandomValues(new Uint8Array(16))
  bytes[6] = (bytes[6] & 15) | 64
  bytes[8] = (bytes[8] & 63) | 128
  return Array.from(
    bytes,
    (b, i) => ([4, 6, 8, 10].includes(i) ? '-' : '') + b.toString(16).padStart(2, '0'),
  ).join('')
}

export function checkUrl(value: string) {
  try {
    const u = new URL(value)
    return /^https?:\/\//i.test(value) && !/[\s\\]/.test(value) && !u.username && !u.password
  } catch {
    return false
  }
}
function validList(value: unknown, allowed?: string[]): value is string[] {
  return (
    Array.isArray(value) &&
    new Set(value).size === value.length &&
    value.every((v) => typeof v === 'string' && (!allowed || allowed.includes(v)))
  )
}
function label(value: unknown, max: number) {
  return typeof value === 'string' && value.trim() !== '' && value.length <= max
}
export function restore(json: string, toolIds: string[]): Workspace {
  const data: Workspace = JSON.parse(json)
  const keys = Object.keys(panels)
  if (
    data?.version !== 1 ||
    !label(data.name, 24) ||
    typeof data.theme !== 'string' ||
    !Object.hasOwn(themes, data.theme) ||
    typeof data.note !== 'string' ||
    (data.activityAt !== undefined &&
      (!Number.isInteger(data.activityAt) || data.activityAt < 0 || data.activityAt > keys.length)) ||
    (data.wide !== undefined && !validList(data.wide, Object.keys(widgets))) ||
    (data.quick !== undefined &&
      (!validList(data.quick, Object.keys(shortcuts)) || data.quick.length > 6)) ||
    (data.hideActivity !== undefined && typeof data.hideActivity !== 'boolean') ||
    (data.releases !== undefined && !validPlans(data.releases)) ||
    (data.knowledge !== undefined && !validLibrary(data.knowledge)) ||
    (data.incidents !== undefined &&
      (!Array.isArray(data.incidents) ||
        data.incidents.length > 100 ||
        !data.incidents.every(validIncident) ||
        new Set(data.incidents.map((item) => item.id)).size !== data.incidents.length)) ||
    (data.scripts !== undefined && !validScripts(data.scripts)) ||
    (data.requests !== undefined &&
      (!Array.isArray(data.requests) ||
        data.requests.length > 50 ||
        !data.requests.every(validFavorite))) ||
    !validList(data.layout, keys) ||
    data.layout.length !== keys.length ||
    !validList(data.hidden, keys) ||
    data.hidden.length === keys.length ||
    !validList(data.pins, toolIds) ||
    !validList(data.recent) ||
    !Array.isArray(data.apps) ||
    !Array.isArray(data.tasks)
  )
    throw Error('工作台备份格式错误或版本不兼容')
  const ids = new Set(toolIds)
  for (const item of [...data.apps, ...data.tasks]) {
    if (!label(item?.id, 80) || ids.has(item.id)) throw Error('记录编号无效或重复')
    ids.add(item.id)
  }
  for (const app of data.apps) {
    if (
      !label(app.name, 40) ||
      !label(app.group, 24) ||
      typeof app.pinned !== 'boolean' ||
      !(app.icon === '' || brands.includes(app.icon)) ||
      !app.urls ||
      typeof app.urls !== 'object' ||
      Array.isArray(app.urls) ||
      !Object.entries(app.urls).every(
        ([env, url]) => environments.includes(env as Env) && typeof url === 'string' && checkUrl(url),
      )
    )
      throw Error('应用配置或地址无效')
  }
  if (
    !data.tasks.every(
      (t) =>
        label(t.title, 160) &&
        typeof t.done === 'boolean' &&
        (t.dueAt === undefined ||
          (Number.isSafeInteger(t.dueAt) && t.dueAt > 0 && t.dueAt <= 8640000000000000)) &&
        (t.reminder === undefined ||
          (t.dueAt !== undefined && ['read', 'archive'].includes(t.reminder))) &&
        (t.completedAt === undefined ||
          (t.done &&
            Number.isSafeInteger(t.completedAt) &&
            t.completedAt > 0 &&
            t.completedAt <= 8640000000000000)),
    )
  )
    throw Error('待办数据无效')
  const links = data.tasks.flatMap((t) => (t.incidentId === undefined ? [] : [t.incidentId]))
  const records = new Set(data.incidents?.map((r) => r.id))
  if (new Set(links).size !== links.length || links.some((id) => !records.has(id)))
    throw Error('待办关联的排查记录无效或重复')
  if (!validList(data.recent, [...toolIds, ...data.apps.map((a) => a.id)]) || data.recent.length > 8)
    throw Error('最近使用列表无效')
  return data
}

export function move<T>(list: T[], from: number, to: number) {
  if (from < 0 || to < 0 || from >= list.length || to >= list.length) return
  list.splice(to, 0, ...list.splice(from, 1))
}
