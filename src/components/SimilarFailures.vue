<script setup lang="ts">
import { ref, watch } from 'vue'
import { History, ChevronRight } from '@lucide/vue'
import { api } from '../api'
import { shortDate } from '../development'
import type { Report, Entry } from '../diagnostics'
import Modal from './Modal.vue'
type Match = { entry: Entry; sameJob: boolean; sameEvidence: boolean }
const props = defineProps<{ id: string }>()
const emit = defineEmits<{ capture: [report: Report] }>()
const items = ref<Match[]>([]),
  error = ref(''),
  busy = ref(false),
  detail = ref<Report>()
let ticket = 0
async function load() {
  const n = ++ticket
  items.value = []
  detail.value = undefined
  busy.value = true
  error.value = ''
  try {
    const data = await api<Match[]>('diagnostics/' + props.id + '/similar')
    if (n === ticket) items.value = data
  } catch (e) {
    if (n === ticket) error.value = (e as Error).message
  } finally {
    if (n === ticket) busy.value = false
  }
}
watch(() => props.id, load, { immediate: true })
async function open(id: string) {
  const n = ++ticket
  busy.value = true
  error.value = ''
  try {
    const data = await api<Report>('diagnostics/' + id)
    if (n === ticket) detail.value = data
  } catch {
    if (n === ticket) error.value = '未能读取相似报告，可能已被删除。'
  } finally {
    if (n === ticket) busy.value = false
  }
}
</script>
<template>
  <div class="similar">
    <h3 class="row">
      <History />相似故障<em v-if="items.length">{{ items.length }}</em>
    </h3>
    <small v-if="busy">正在读取…</small>
    <div class="row wrap" v-if="error">
      <small class="red">{{ error }}</small
      ><button @click="load">刷新匹配</button>
    </div>
    <small v-else-if="!busy && !items.length">暂无匹配的历史报告</small>
    <template v-if="items.length">
      <small>同类历史报告，按日志特征和任务匹配。实际原因需另行核实。</small>
      <button
        class="row"
        v-for="m in items"
        :key="m.entry.id"
        :disabled="busy"
        @click="open(m.entry.id)"
      >
        <span class="grow"
          ><b>{{ m.entry.job }} #{{ m.entry.number }}</b>
          <small
            >{{ shortDate(m.entry.at) }} · {{ m.sameJob ? '同一任务' : '跨任务'
            }}{{ m.sameEvidence ? ' · 日志特征相同' : ' · 同类错误'
            }}{{ m.entry.model ? ' · 已复核' : '' }}</small
          > </span
        ><ChevronRight />
      </button>
    </template>
  </div>
  <Modal v-if="detail" title="相似故障" @close="detail = undefined">
    <div class="stack related">
      <small
        >{{ detail.entry.job }} #{{ detail.entry.number }} · {{ shortDate(detail.entry.at) }} 生成</small
      >
      <h2>{{ detail.entry.category }}</h2>
      <code v-for="item in detail.analysis.evidence" :key="item.line"
        >L{{ item.line }} · {{ item.text }}</code
      >
      <small v-if="detail.analysis.partial">仅分析了部分日志。</small>
      <div>
        <h3>建议排查</h3>
        <p>{{ detail.analysis.guidance.fix }}</p>
      </div>
      <div>
        <h3>验证步骤</h3>
        <p>{{ detail.analysis.guidance.verification }}</p>
      </div>
      <div v-if="detail.answer">
        <h3>AI 复核 · {{ detail.entry.model }}</h3>
        <p>{{ detail.answer }}</p>
      </div>
    </div>
    <footer>
      <button @click="detail = undefined">返回当前报告</button
      ><button class="primary" @click="emit('capture', detail)">保存到知识库</button>
    </footer>
  </Modal>
</template>
<style scoped>
.similar {
  display: grid;
  gap: 10px;
  grid-template-columns: minmax(0, 1fr);
}
.similar button {
  padding: 10px 12px;
  white-space: normal;
}
.similar button small {
  display: block;
  margin-top: 5px;
}
.similar h3 svg {
  color: var(--blue);
}
.related {
  overflow-wrap: anywhere;
}
.related p,
.related code {
  white-space: pre-wrap;
  line-height: 1.7;
}
.related code {
  background: var(--soft);
  border-radius: 9px;
  padding: 10px;
}
</style>
