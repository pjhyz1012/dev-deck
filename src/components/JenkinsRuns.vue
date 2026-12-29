<script setup lang="ts">
import { ref, onMounted, onBeforeUnmount, nextTick, computed } from 'vue'
import { RefreshCw, Terminal, Clock3 } from '@lucide/vue'
import { api } from '../api'
import { statuses, shortDate } from '../development'
import { type Run, reason } from '../jenkins'
import Modal from './Modal.vue'
const emit = defineEmits<{ local: [id: string] }>()
const props = defineProps<{ revision: string }>()
const runs = ref<Run[]>([]),
  error = ref(''),
  busy = ref(false)
const tracking = ref(new Set<string>()),
  issues = ref<Record<string, string>>({})
const messages: Record<string, string> = {
  QUEUED: '排队中',
  SUBMITTING: '提交中',
  UNKNOWN: '提交结果待核实',
  MISSING: '队列已失效',
  DENIED: '权限不足',
  REJECTED: '提交被拒绝',
}
const detail: Record<string, string> = {
  UNKNOWN: '请先到 Jenkins 核对队列和构建记录，避免重复提交。',
  MISSING: '未找到对应队列号，请到 Jenkins 核对。可以稍后重查。',
  DENIED: '请核对该任务的 Job/Build 权限和 API Token。',
  REJECTED: '请检查参数定义、任务状态及 Jenkins 访问限制。',
}
function active(r: Run) {
  return ['SUBMITTING', 'QUEUED', 'RUNNING'].includes(r.state) && r.connection === props.revision
}
const count = computed(() => runs.value.filter(active).length)
let timer = 0,
  disposed = false,
  generation = 0
async function load() {
  const gen = ++generation
  error.value = ''
  busy.value = true
  try {
    const data = await api<Run[]>('jenkins/runs')
    if (gen === generation) runs.value = data
  } catch (e) {
    if (gen === generation) error.value = reason(e)
  } finally {
    if (gen === generation) busy.value = false
  }
}
function prepend(run: Run) {
  generation++
  busy.value = false
  error.value = ''
  runs.value = [run, ...runs.value.filter((r) => r.id !== run.id)].slice(0, 100)
  void update(run)
}
async function update(r: Run) {
  if (tracking.value.has(r.id) || (!active(r) && r.state !== 'MISSING')) return
  tracking.value.add(r.id)
  try {
    const fresh = await api<Run>('jenkins/runs/' + r.id + '/refresh', 'POST', 40000)
    const i = runs.value.findIndex((x) => x.id === r.id)
    if (i >= 0) runs.value[i] = fresh
    delete issues.value[r.id]
  } catch (e) {
    issues.value[r.id] = reason(e)
  } finally {
    tracking.value.delete(r.id)
  }
}
async function poll() {
  if (!document.hidden && !busy.value) {
    const targets = runs.value.filter(active)
    for (let i = 0; i < targets.length && !disposed; i += 4)
      await Promise.all(targets.slice(i, i + 4).map(update))
  }
  if (!disposed) timer = window.setTimeout(poll, 4000)
}
const logTarget = ref<Run>(),
  text = ref(''),
  logError = ref(''),
  follow = ref(true),
  pre = ref<HTMLElement>()
let logTimer = 0,
  position = 0,
  logVersion = 0
function stop() {
  logVersion++
  clearTimeout(logTimer)
  logTarget.value = undefined
}
async function read(version: number) {
  const r = logTarget.value
  if (!r || logVersion !== version) return
  try {
    const chunk = await api<{ text: string; next: number; more: boolean }>(
      'jenkins/runs/' + r.id + '/log?start=' + position,
    )
    if (logVersion !== version) return
    if (chunk.next < position) text.value = ''
    position = chunk.next
    text.value = (text.value + chunk.text).slice(-250000)
    await nextTick()
    if (pre.value && follow.value) pre.value.scrollTop = pre.value.scrollHeight
    if (logVersion === version && (chunk.more || runs.value.some((x) => x.id === r.id && active(x))))
      logTimer = window.setTimeout(() => read(version), 2000)
  } catch (e) {
    if (logVersion === version) logError.value = reason(e)
  }
}
function open(r: Run) {
  stop()
  logTarget.value = r
  text.value = logError.value = ''
  position = 0
  follow.value = true
  void read(logVersion)
}
onMounted(async () => {
  await load()
  if (!disposed) void poll()
})
onBeforeUnmount(() => {
  disposed = true
  clearTimeout(timer)
  stop()
})
defineExpose({ load, prepend, count })
</script>
<template>
  <div class="stack">
    <header class="wrap">
      <small>最近 100 次工作台提交 · 自动更新排队和运行状态</small>
      <button :disabled="busy" @click="load"><RefreshCw />刷新历史</button>
    </header>
    <p v-if="error" class="red">{{ error }}</p>
    <div v-else-if="!runs.length" class="empty">
      {{ busy ? '正在读取…' : '还没有通过工作台发起构建' }}
    </div>
    <div v-for="r in runs" :key="r.id" class="record">
      <div class="row wrap">
        <b class="grow">{{ r.path }} {{ r.number ? '#' + r.number : '' }}</b>
        <strong :class="{ ok: r.state === 'SUCCESS', live: active(r) }">{{
          messages[r.state] || statuses[r.state] || r.state
        }}</strong>
        <button
          v-if="r.connection === revision && (active(r) || r.state === 'MISSING')"
          class="icon"
          aria-label="更新状态"
          :disabled="tracking.has(r.id)"
          @click="update(r)"
        >
          <RefreshCw />
        </button>
        <button
          v-if="r.connection === revision && r.number && ['FAILURE', 'UNSTABLE'].includes(r.state)"
          @click="emit('local', r.id)"
        >
          本地诊断
        </button>
        <button v-if="r.number && r.connection === revision" @click="open(r)">
          <Terminal />查看日志
        </button>
      </div>
      <small class="row wrap"
        ><Clock3 />{{ new Date(r.at).getFullYear() }} · {{ shortDate(r.at) }} · {{ r.owner }}
        {{ r.queue ? ' · 队列 #' + r.queue : '' }}
        {{ r.connection !== revision ? ' · 历史连接' : '' }}</small
      >
      <p v-if="issues[r.id] || detail[r.state]" class="red">{{ issues[r.id] || detail[r.state] }}</p>
    </div>
  </div>
  <Modal v-if="logTarget" :title="logTarget.path + ' · #' + logTarget.number" @close="stop">
    <div class="stack">
      <p v-if="logError" class="red">{{ logError }}</p>
      <pre ref="pre">{{ text || '暂无日志' }}</pre>
      <footer>
        <label class="check"><input type="checkbox" v-model="follow" />自动滚动</label>
        <button @click="open(logTarget)">重新读取</button>
      </footer>
    </div></Modal
  >
</template>
<style scoped>
.record {
  border-top: 1px solid var(--line);
  padding: 14px 0 0;
  display: grid;
  gap: 8px;
  overflow-wrap: anywhere;
}
.record b {
  min-width: 130px;
}
.record small svg {
  width: 14px;
  height: 14px;
}
strong {
  font-size: 13px;
  color: var(--red);
}
.ok {
  color: #15a278;
}
.live {
  color: var(--blue);
}
pre {
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  background: #0e192b;
  color: #dbebff;
  max-height: 60vh;
  overflow: auto;
  padding: 15px;
  border-radius: 12px;
  line-height: 1.65;
}
</style>
