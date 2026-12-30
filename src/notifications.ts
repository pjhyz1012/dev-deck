import { computed, ref, onMounted, onUnmounted, reactive, type Ref } from 'vue'
import { api, serverMode } from './api'
import type { Workspace } from './model'

export const categories = {
  build: '构建',
  diagnostic: '构建诊断',
  review: '代码审核',
  service: '服务健康',
  release: '发布计划',
  task: '待办',
  report: '工作报告',
}
export type Notice = {
  id: string
  kind: keyof typeof categories
  title: string
  detail: string
  project: string
  target: string
  at: number
  unread: boolean
  archived: boolean
}
type View = {
  items: Notice[]
  checked: number
  busy: boolean
  interval: number
  issues: string[]
  channels: string[]
  failedHooks: string[]
}
type Action = 'read' | 'unread' | 'archive' | 'restore'

export function useInbox(workspace: Ref<Workspace>, now: Ref<Date>) {
  const view = ref<View>({
    items: [],
    checked: 0,
    busy: false,
    interval: 0,
    issues: [],
    channels: [],
    failedHooks: [],
  })
  const error = ref('')
  const writing = ref(false)
  const items = computed<Notice[]>(() => {
    if (serverMode) return view.value.items
    return workspace.value.tasks
      .filter((t) => !t.done && t.dueAt && t.dueAt <= now.value.getTime())
      .map((t) => ({
        id: t.id,
        kind: 'task' as const,
        title: '待办已到期',
        detail: t.title,
        project: '',
        target: t.id,
        at: t.dueAt!,
        unread: !t.reminder,
        archived: t.reminder === 'archive',
      }))
      .sort((a, b) => b.at - a.at)
  })
  const count = computed(() => items.value.filter((n) => n.unread && !n.archived).length)
  let timer = 0,
    serial = 0
  let disposed = false
  function schedule() {
    clearTimeout(timer)
    if (!disposed && !document.hidden && serverMode)
      timer = window.setTimeout(() => refresh(), view.value.busy ? 1500 : 30000)
  }
  async function refresh(scan = false) {
    if (!serverMode || writing.value || disposed) return
    const ticket = ++serial
    if (scan) writing.value = true
    try {
      if (scan) await api('notifications/scan', 'POST')
      const data = await api<View>('notifications')
      if (ticket === serial) {
        view.value = data
        error.value = ''
      }
    } catch (e) {
      if (ticket === serial) error.value = (e as Error).message
    } finally {
      if (ticket === serial) {
        writing.value = false
        schedule()
      }
    }
  }
  async function mark(rows: Notice[], action: Action) {
    if (!rows.length || writing.value) return
    const ids = rows.map((n) => n.id)
    if (!serverMode) {
      for (const t of workspace.value.tasks.filter((t) => ids.includes(t.id))) {
        if (action === 'unread') delete t.reminder
        else t.reminder = action === 'archive' ? 'archive' : 'read'
      }
      return
    }
    ++serial
    writing.value = true
    try {
      view.value = await api<View>('notifications', 'PUT', { ids, action })
      error.value = ''
    } catch (e) {
      error.value = (e as Error).message
    } finally {
      writing.value = false
      schedule()
    }
  }
  function visibility() {
    if (!document.hidden) void refresh()
  }
  onMounted(() => {
    if (serverMode) {
      document.addEventListener('visibilitychange', visibility)
      void refresh()
    }
  })
  onUnmounted(() => {
    disposed = true
    clearTimeout(timer)
    document.removeEventListener('visibilitychange', visibility)
  })
  return reactive({ view, items, count, writing, error, refresh, mark })
}
export type Inbox = ReturnType<typeof useInbox>
