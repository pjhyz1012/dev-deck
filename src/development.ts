import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { api, serverMode } from './api'

export interface Project {
  id: string
  name: string
  gitlabId: string
  jobPath: string
  agentProject: string
  agentJob: string
  revision: number
}
export interface Build {
  number: number
  result: string
  timestamp: number
  duration: number
  url: string
  taskId: number | null
}
export interface Change {
  number: string
  title: string
  author: string
  date: string
  url: string
}
export const labels = { builds: '最近构建', commits: '最近提交', merges: '待合并 MR' }
export type Tab = keyof typeof labels
export type BuildView = 'log' | 'diagnosis'
export const statuses: Record<string, string> = {
  SUCCESS: '成功',
  RUNNING: '运行中',
  FAILURE: '失败',
  ABORTED: '已中止',
  UNSTABLE: '不稳定',
  PENDING: '排队中',
  SUCCEEDED: '诊断完成',
  FAILED: '诊断失败',
  TIMED_OUT: '超时',
  PARTIAL: '部分完成',
  CANCELLED: '已取消',
  NOT_BUILT: '未构建',
  UNKNOWN: '未知',
}
export const isAlert = (b: Build) => b.result === 'FAILURE' || b.result === 'UNSTABLE'
export function duration(ms: number) {
  const seconds = Math.round(ms / 1000)
  return seconds < 60
    ? seconds + ' 秒'
    : Math.floor(seconds / 60) + ' 分 ' + String(seconds % 60).padStart(2, '0') + ' 秒'
}
export function shortDate(date: number | string) {
  return new Date(date).toLocaleString('zh-CN', {
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
    hour12: false,
  })
}

export function useDevelopment(active: () => boolean) {
  const list = ref<Project[]>([])
  const selected = ref('')
  const project = computed(() => list.value.find((p) => p.id === selected.value))
  const connections = ref({ gitlab: false, jenkins: false, agent: false })
  const tab = ref<Tab>('builds')
  const streams = reactive<{ builds: Build[]; commits: Change[]; merges: Change[] }>({
    builds: [],
    commits: [],
    merges: [],
  })
  const errors = reactive({ builds: '', commits: '', merges: '' })
  const busy = reactive({ builds: false, commits: false, merges: false })
  const failure = ref('')
  const loading = ref(false)
  const alerts = computed(() => streams.builds.filter(isAlert))
  const finished = computed(() =>
    streams.builds.filter((b) => ['SUCCESS', 'FAILURE', 'UNSTABLE'].includes(b.result)),
  )
  const rate = computed(() =>
    finished.value.length
      ? Math.round(
          (finished.value.filter((b) => b.result === 'SUCCESS').length * 100) / finished.value.length,
        )
      : null,
  )
  function reason(key: Tab) {
    if (failure.value) return failure.value
    const p = project.value
    if (!p) return ''
    if (key === 'builds') {
      if (!p.jobPath) return '请在项目中填写 Jenkins 任务路径'
      if (!connections.value.jenkins) return '请在服务端配置 Jenkins 地址、用户名和令牌'
    } else {
      if (!p.gitlabId) return '请在项目中填写 GitLab 数字项目 ID'
      if (!connections.value.gitlab) return '请在服务端配置 GitLab 地址和令牌'
    }
    return errors[key]
  }
  const requests = { builds: 0, commits: 0, merges: 0 }
  let timer: number
  let version = 0
  function schedule() {
    clearTimeout(timer)
    if (!active() || !project.value || document.hidden) return
    const running = streams.builds.some((b) => b.result === 'RUNNING')
    if (running && !errors.builds) timer = window.setTimeout(() => refresh('builds', true), 8000)
  }
  async function refresh(key: Tab, quiet = false) {
    const ticket = ++requests[key]
    errors[key] = ''
    if (!project.value || reason(key)) return
    if (key === 'builds') clearTimeout(timer)
    busy[key] = !quiet
    try {
      const prefix = 'projects/' + selected.value + '/'
      if (key === 'builds') {
        const data = await api<Build[]>(prefix + 'builds')
        if (ticket === requests[key]) streams.builds = data
      } else {
        const data = await api<Change[]>(prefix + 'git/' + key)
        if (ticket === requests[key]) streams[key] = data
      }
    } catch (e) {
      if (ticket === requests[key]) errors[key] = (e as Error).message
    } finally {
      if (ticket === requests[key]) {
        busy[key] = false
        if (key === 'builds') schedule()
      }
    }
  }
  function refreshAll() {
    if (failure.value) return init()
    for (const key of Object.keys(labels) as Tab[]) refresh(key)
  }
  function choose(id: string) {
    clearTimeout(timer)
    selected.value = id
    tab.value = project.value?.jobPath ? 'builds' : 'commits'
    for (const key of Object.keys(labels) as Tab[]) {
      requests[key]++
      streams[key] = []
      errors[key] = ''
      busy[key] = false
    }
    refreshAll()
  }
  async function init(id = selected.value) {
    if (!serverMode) return
    const ticket = ++version
    loading.value = true
    failure.value = ''
    try {
      const [items, config] = await Promise.all([
        api<Project[]>('projects'),
        api<typeof connections.value>('connections'),
      ])
      if (ticket !== version) return
      list.value = items
      connections.value = config
      choose(items.some((p) => p.id === id) ? id : items[0]?.id || '')
    } catch (e) {
      if (ticket === version) failure.value = (e as Error).message
    } finally {
      if (ticket === version) loading.value = false
    }
  }
  function visibility() {
    if (!document.hidden && active() && project.value) refreshAll()
    else clearTimeout(timer)
  }
  watch(active, visibility)
  onMounted(() => {
    if (!serverMode) return
    document.addEventListener('visibilitychange', visibility)
    init()
  })
  onBeforeUnmount(() => {
    document.removeEventListener('visibilitychange', visibility)
    version++
    for (const key of Object.keys(labels) as Tab[]) requests[key]++
    clearTimeout(timer)
  })
  return reactive({
    list,
    project,
    selected,
    connections,
    tab,
    streams,
    errors,
    busy,
    failure,
    loading,
    alerts,
    finished,
    rate,
    reason,
    init,
    refresh,
    refreshAll,
    choose,
  })
}
export type Development = ReturnType<typeof useDevelopment>
