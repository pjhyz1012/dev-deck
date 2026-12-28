import { api, ApiError, serverMode, session } from './api'
import { ref, watch, onUnmounted } from 'vue'
import { initial, restore, type Workspace } from './model'
import { toolIds } from './catalog'
const key = 'devdeck.workspace.v1'
function localWorkspace() {
  const warning = ref('')
  let snapshot: string | null = null
  let locked = false
  function read() {
    try {
      snapshot = localStorage.getItem(key)
      if (snapshot !== null) return restore(snapshot, toolIds)
    } catch {
      locked = true
      warning.value = '无法读取本地数据，已暂停保存以保护原始记录。请检查浏览器存储或导出当前内容。'
    }
    return initial()
  }
  const data = ref<Workspace>(read())
  watch(
    data,
    (value) => {
      if (locked) return
      try {
        if (localStorage.getItem(key) !== snapshot) {
          locked = true
          warning.value = '其他标签页已更新工作台，本页暂停保存。可先导出本页数据，再刷新查看更新。'
          return
        }
        const next = JSON.stringify(value)
        localStorage.setItem(key, next)
        snapshot = next
        warning.value = ''
      } catch {
        warning.value = '保存失败，请检查浏览器存储权限及剩余空间。'
      }
    },
    { deep: true },
  )
  return { data, warning }
}

let loaded: Workspace
let revision = 0
export async function prepareWorkspace() {
  const result = await api<{ data: Workspace | null; revision: number }>('workspace')
  revision = result.revision
  loaded = result.data
    ? restore(JSON.stringify(result.data), toolIds)
    : { ...initial(), name: session.username.slice(0, 24) }
}

export function useWorkspace() {
  if (!serverMode)
    return { ...localWorkspace(), saving: ref(false), retry: () => {}, canRetry: ref(false) }
  const data = ref(loaded)
  const warning = ref('')
  const saving = ref(false)
  const canRetry = ref(false)
  let dirty = false,
    locked = false,
    writing = false
  let timer: number
  function schedule() {
    dirty = true
    if (locked) return
    saving.value = true
    clearTimeout(timer)
    timer = window.setTimeout(send, 300)
  }
  async function send() {
    if (writing || locked || !dirty) return
    writing = true
    canRetry.value = false
    saving.value = true
    try {
      while (dirty) {
        dirty = false
        const next = await api<{ revision: number }>('workspace', 'PUT', { revision, data: data.value })
        revision = next.revision
      }
      warning.value = ''
    } catch (e) {
      dirty = true
      locked = e instanceof ApiError && [401, 403, 409].includes(e.status)
      warning.value = (e as Error).message + '。本页尚未保存，可先到个人设置导出备份。'
      canRetry.value = !locked
    } finally {
      writing = false
      saving.value = false
    }
  }
  watch(data, schedule, { deep: true, flush: 'sync' })
  function warn(e: BeforeUnloadEvent) {
    if (dirty || writing) e.preventDefault()
  }
  window.addEventListener('beforeunload', warn)
  onUnmounted(() => {
    clearTimeout(timer)
    window.removeEventListener('beforeunload', warn)
  })
  return { data, warning, saving, canRetry, retry: send }
}
