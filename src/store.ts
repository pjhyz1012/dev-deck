import { ref, watch } from 'vue'
import { initial, restore, type Workspace } from './model'
import { toolIds } from './catalog'
const key = 'devdeck.workspace.v1'
export function useWorkspace() {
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
