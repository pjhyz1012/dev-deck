<script setup lang="ts">
import { computed, ref, watch, nextTick } from 'vue'
import { Search, CornerDownLeft, Clock3, ArrowUpRight, Plus } from '@lucide/vue'
import { catalog, toolIds } from '../catalog'
import { environments, type Shortcut, type Env } from '../model'
import { timestamp } from '../transforms'
import Modal from './Modal.vue'
import type { Component } from 'vue'
const props = defineProps<{ apps: Shortcut[] }>()
const emit = defineEmits<{
  close: []
  action: [id: string, env?: Env, value?: string]
  task: [title: string]
  note: [text: string]
}>()
const query = ref('')
const index = ref(0)
type Result = { title: string; sub: string; icon: Component; run: () => void }
const results = computed(() => {
  const q = query.value.trim().toLowerCase()
  const rows: Result[] = []
  const cmd = query.value.trim().match(/^(todo|note)\s+(.+)/i)
  if (cmd && cmd[2].length <= 160) {
    const isTask = cmd[1].toLowerCase() === 'todo'
    rows.push({
      title: cmd[2],
      icon: Plus,
      sub: isTask ? '新增待办' : '追加随手记',
      run: () => (isTask ? emit('task', cmd[2]) : emit('note', cmd[2])),
    })
  }
  const time = q.replace(/^time\s+/, '')
  if (/^-?(\d{10}|\d{13}|0)$/.test(time))
    rows.push({
      title: timestamp(time).split('（')[0],
      sub: '本地时间',
      icon: Clock3,
      run: () => emit('action', 'time', undefined, time),
    })
  const env = environments.find((e) => q.startsWith(e.toLowerCase() + ' '))
  const keyword = env ? q.slice(env.length).trim() : q
  for (const a of props.apps) {
    if ((a.name + ' ' + a.group).toLowerCase().includes(keyword) && (!env || a.urls[env]))
      rows.push({
        title: a.name,
        sub: env || a.group,
        icon: ArrowUpRight,
        run: () => emit('action', a.id, env),
      })
  }
  for (const id of toolIds) {
    const tool = catalog[id]
    if ((id + ' ' + tool.name).toLowerCase().includes(q))
      rows.push({ title: tool.name, sub: '开发工具', icon: tool.icon, run: () => emit('action', id) })
  }
  return rows
})
watch(query, () => (index.value = 0))
const list = ref<HTMLElement>()
function move(n: number) {
  if (!results.value.length) return
  index.value = (index.value + n + results.value.length) % results.value.length
  nextTick(() => list.value?.children[index.value]?.scrollIntoView({ block: 'nearest' }))
}
function execute(e: KeyboardEvent) {
  if (!e.isComposing) results.value[index.value]?.run()
}
</script>
<template>
  <Modal title="快捷命令" @close="emit('close')">
    <div class="search-input row">
      <Search /><input
        v-model="query"
        autofocus
        placeholder="搜索应用、工具或输入命令"
        aria-label="搜索"
        @keydown.down.prevent="move(1)"
        @keydown.up.prevent="move(-1)"
        @keydown.enter.prevent="execute"
      />
    </div>
    <div class="results" ref="list">
      <button
        class="plain"
        v-for="(r, i) in results"
        :key="i"
        :class="{ selected: i === index }"
        @click="r.run"
      >
        <component :is="r.icon" /><span>{{ r.title }}</span
        ><i /><small>{{ r.sub }}</small
        ><CornerDownLeft v-if="index === i" />
      </button>
      <p v-if="!results.length" class="empty">没有匹配项</p>
    </div>
    <p>试试 todo 内容、note 内容、time 时间戳、prod 应用名</p>
  </Modal>
</template>
