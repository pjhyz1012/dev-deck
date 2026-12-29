<script setup lang="ts">
import { ref, computed, onMounted } from 'vue'
import { Sparkles, ClipboardCheck } from '@lucide/vue'
import Modal from './Modal.vue'
import type { ReviewTarget } from '../reviews'
import { api } from '../api'
import type { Project, Change } from '../development'
import { summarize, changeContext, type Diff } from '../insights'
const props = defineProps<{ project: Project; change: Change; kind: 'merges' | 'commits' }>()
defineEmits<{ report: [target: ReviewTarget]; close: []; ask: [text: string] }>()
const data = ref<Diff>()
const error = ref('')
const busy = ref(false)
const query = ref('')
const summary = computed(() => data.value && summarize(data.value))
const label = props.project.name + ' · ' + props.change.number + ' · ' + props.change.title
const shown = computed(
  () =>
    data.value?.files.filter((f) =>
      (f.path + ' ' + f.from).toLowerCase().includes(query.value.toLowerCase()),
    ) || [],
)
async function load() {
  busy.value = true
  error.value = ''
  try {
    const id = props.change.number.replace(/^!/, '')
    data.value = await api<Diff>(
      'projects/' +
        props.project.id +
        '/changes/' +
        props.kind +
        '/' +
        encodeURIComponent(id) +
        '?revision=' +
        props.project.revision,
    )
  } catch (e) {
    error.value = (e as Error).message
  } finally {
    busy.value = false
  }
}
onMounted(load)
</script>
<template>
  <Modal class="diff-window" :title="'变更分析 · ' + change.number" @close="$emit('close')">
    <div class="title">
      {{ change.title }}<small>{{ project.name }} · {{ change.author }}</small>
    </div>
    <p v-if="busy">正在读取变更清单…</p>
    <p class="red" role="alert" v-else-if="error">{{ error }} <button @click="load">重试</button></p>
    <template v-else-if="data && summary">
      <div class="row wrap metrics">
        <b>{{ data.files.length }} 个文件</b><strong>+{{ summary.added }}</strong
        ><span class="red">−{{ summary.removed }}</span
        ><i />
        <button
          class="primary"
          @click="
            $emit('report', {
              projectId: project.id,
              revision: project.revision,
              kind,
              ref: change.number.replace(/^!/, ''),
            })
          "
        >
          <ClipboardCheck />生成审查报告
        </button>
        <button :disabled="!data.files.length" @click="$emit('ask', changeContext(label, data))">
          <Sparkles />AI 评审建议
        </button>
      </div>
      <p>
        统计 GitLab 返回的前 100 个文件及可见差异行。<span v-if="data.limited" class="red"
          >存在未展开内容或达到上限，统计可能不完整。</span
        >
      </p>
      <div class="checks" v-if="summary.checks.length">
        <b>建议核对</b>
        <p v-for="item in summary.checks" :key="item">{{ item }}</p>
      </div>
      <input type="search" v-model="query" aria-label="筛选变更文件" placeholder="按路径筛选文件" />
      <div class="files">
        <div class="row" v-for="(f, i) in shown" :key="i">
          <small>{{ f.action }}</small><code class="grow"
            >{{ f.from ? f.from + ' → ' : '' }}{{ f.path
            }}<small v-for="hint in f.signals" :key="hint" class="signal">{{ hint }}</small></code
          >
          <small v-if="f.incomplete">未完整统计</small
          ><template v-else
            ><strong>+{{ f.added }}</strong
            ><span class="red">−{{ f.removed }}</span></template
          >
        </div>
        <p v-if="!shown.length">{{ query ? '没有匹配的路径' : '没有可显示的变更文件' }}</p>
      </div>
    </template>
  </Modal>
</template>
<style scoped>
.signal {
  display: block;
  font-family: inherit;
  color: var(--text);
  padding-top: 5px;
}
.diff-window {
  width: min(720px, 95vw);
}
.diff-window :deep(.modal) {
  gap: 14px;
}
.title {
  font-size: 16px;
  overflow-wrap: anywhere;
  font-weight: 600;
}
.title small {
  display: block;
  margin-top: 6px;
  font-weight: 400;
}
.checks {
  padding: 14px;
  background: var(--soft);
  border-radius: 12px;
}
.checks b {
  display: block;
  margin-bottom: 5px;
}
.metrics {
  font-variant-numeric: tabular-nums;
  gap: 14px;
}
strong {
  color: var(--green, #12936d);
}
.files {
  max-height: 36vh;
  overflow: auto;
}
.files > div {
  padding: 12px 0;
  border-top: 1px solid var(--line);
  font-size: 13px;
}
</style>
