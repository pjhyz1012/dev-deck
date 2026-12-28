import { api, ApiError, serverMode, session } from './api'
import { ref, watch, onUnmounted } from 'vue'
import { initial, restore, type Workspace } from './model'
import { toolIds } from './catalog'
const key = 'devdeck.workspace.v1'
const previousKey = key + '.previous'
export async function previousWorkspace() {
  const data = serverMode
    ? await api<Workspace>('workspace/previous')
    : JSON.parse(localStorage.getItem(previousKey) || 'null')?.data
  return restore(JSON.stringify(data), toolIds)
}
function localWorkspace() {
  const previousAt = ref(0)
  try {
    previousAt.value = JSON.parse(localStorage.getItem(previousKey) || 'null')?.at || 0
  } catch {
    /* A missing checkpoint does not block the workspace. */
  }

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
  async function replace(next: Workspace) {
    if (locked || warning.value || localStorage.getItem(key) !== snapshot)
      throw Error('工作台已变化，请刷新后重试')
    const old = localStorage.getItem(previousKey)
    const at = Date.now()
    const serialized = JSON.stringify(next)
    try {
      localStorage.setItem(previousKey, JSON.stringify({ at, data: data.value }))
      localStorage.setItem(key, serialized)
    } catch {
      if (old === null) localStorage.removeItem(previousKey)
      else localStorage.setItem(previousKey, old)
      throw Error('空间不足或存储不可用，未替换工作台')
    }
    previousAt.value = at
    snapshot = serialized
    data.value = next
  }
  return { data, warning, replace, previousAt }
}

let loaded: Workspace
let revision = 0,
  previousTime = 0
export async function prepareWorkspace() {
  const result = await api<{ data: Workspace | null; revision: number; previousAt: number }>('workspace')
  previousTime = result.previousAt || 0
  revision = result.revision
  loaded = result.data
    ? restore(JSON.stringify(result.data), toolIds)
    : { ...initial(), name: session.username.slice(0, 24) }
}

export function useWorkspace() {
  if (!serverMode)
    return { ...localWorkspace(), saving: ref(false), retry: () => {}, canRetry: ref(false) }
  const data = ref(loaded)
  const previousAt = ref(previousTime)
  let replacing = false
  const warning = ref('')
  const saving = ref(false)
  const canRetry = ref(false)
  let dirty = false,
    locked = false,
    writing = false
  let timer: number
  async function replace(next: Workspace) {
    if (writing || dirty || locked || saving.value) throw Error('请先完成当前工作台的保存')
    writing = saving.value = true
    try {
      const result = await api<{ revision: number; previousAt: number }>('workspace/restore', 'PUT', {
        revision,
        data: next,
        initial: revision === 0 ? data.value : undefined,
      })
      revision = result.revision
      previousAt.value = result.previousAt
      replacing = true
      data.value = next
    } finally {
      replacing = writing = saving.value = false
    }
  }
  function schedule() {
    if (replacing) return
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
  return { data, warning, saving, canRetry, retry: send, previousAt, replace }
}
