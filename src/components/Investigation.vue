<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import {
  BookPlus,
  ClipboardCheck,
  Download,
  FileSearch,
  Route,
  Search,
  Sparkles,
  TextSearch,
  ListChecks,
  ArrowUpRight,
} from '@lucide/vue'
import { api } from '../api'
import { investigate, markdown, modelDraft, validTrace, type Investigation } from '../investigation'
import { stages } from '../environments'
import type { Development } from '../development'
import type { Workspace } from '../model'
import type { TraceSource, TraceTarget } from '../traces'

const props = defineProps<{
  dev: Development
  workspace: Workspace
  target?: TraceTarget
  active: boolean
  pending: boolean
}>()
defineEmits<{
  capture: [text: string]
  ask: [text: string]
  open: [origin: string, id: string]
  projects: []
}>()
const projectId = ref(props.target?.project || props.dev.selected)
const stage = ref(props.target?.stage || 'TEST')
const project = computed(() => props.dev.list.find((p) => p.id === projectId.value))
const sources = ref<TraceSource[]>([])
const envs = computed(() => [
  ...new Set<string>([
    ...stages,
    ...sources.value
      .filter((s) => s.projectId === projectId.value)
      .map((s) => s.environment.toUpperCase()),
  ]),
])
const mode = ref<'trace' | 'symptom'>('trace')
const trace = ref(props.target?.traceId || ''),
  symptom = ref(''),
  minutes = ref(60)
const busy = ref(''),
  error = ref(''),
  sourceError = ref(false)
const result = ref<Investigation>()
const ready = computed(
  () =>
    !!project.value &&
    !!stage.value &&
    (mode.value === 'trace' ? validTrace(trace.value.trim()) : !!symptom.value.trim()),
)
const covered = computed(() => result.value?.sections.filter((s) => !s.missing).length || 0)
watch(
  () => props.dev.selected,
  (id) => {
    if (!projectId.value) projectId.value = id
  },
)
watch(projectId, () => {
  if (!envs.value.includes(stage.value)) stage.value = 'TEST'
})
watch([projectId, stage, minutes, mode, trace, symptom], () => {
  result.value = undefined
  error.value = ''
})
async function connections() {
  sourceError.value = false
  try {
    sources.value = await api('traces/sources')
  } catch {
    sourceError.value = true
    sources.value = []
  }
}
onMounted(async () => {
  busy.value = '读取连接…'
  await connections()
  busy.value = ''
})
async function run(candidate?: string) {
  if (busy.value || !project.value || !ready.value) return
  const p = { ...project.value }
  error.value = ''
  busy.value = '准备排查…'
  result.value = undefined
  try {
    await connections()
    const input = {
      project: p,
      stage: stage.value,
      minutes: minutes.value,
      trace: candidate || (mode.value === 'trace' ? trace.value.trim() : ''),
      symptom: mode.value === 'symptom' ? symptom.value.trim() : '',
      plans: props.workspace.releases || [],
      incidents: props.workspace.incidents || [],
      sources: sources.value,
      git: props.dev.connections.gitlab,
    }
    const report = await investigate(input, api, (s) => (busy.value = s))
    if (project.value?.revision !== p.revision || project.value?.id !== p.id)
      throw Error('项目配置已变化，请重新排查。')
    if (sourceError.value) report.sections[0].summary = 'SkyWalking 连接读取失败'
    result.value = report
  } catch (e) {
    error.value = (e as Error).message
  } finally {
    busy.value = ''
  }
}
function download(r: Investigation) {
  const file = new Blob([markdown(r)], { type: 'text/markdown;charset=utf-8' })
  const url = URL.createObjectURL(file)
  const a = document.createElement('a')
  a.href = url
  a.download = 'DevDeck-investigation-' + r.at + '.md'
  a.click()
  setTimeout(() => URL.revokeObjectURL(url), 1000)
}
</script>
<template>
  <div v-if="active" class="stack investigation">
    <section class="panel">
      <header class="wrap">
        <div class="grow">
          <h2><FileSearch />智能故障排查</h2>
        </div>
        <div class="tabs">
          <button
            :class="{ selected: mode === 'trace' }"
            :aria-pressed="mode === 'trace'"
            :disabled="!!busy"
            @click="mode = 'trace'"
          >
            <Route />Trace ID
          </button>
          <button
            :class="{ selected: mode === 'symptom' }"
            :aria-pressed="mode === 'symptom'"
            :disabled="!!busy"
            @click="mode = 'symptom'"
          >
            <TextSearch />故障描述
          </button>
        </div>
      </header>
      <form v-if="dev.list.length" class="stack" @submit.prevent="run()">
        <div class="scope">
          <label
            >排查项目<select v-model="projectId" :disabled="!!busy">
              <option v-for="p in dev.list" :key="p.id" :value="p.id">{{ p.name }}</option>
            </select></label
          >
          <label
            >排查环境<select v-model="stage" :disabled="!!busy">
              <option v-for="env in envs" :key="env">{{ env }}</option>
            </select></label
          >
          <label
            >Loki 时间范围<select v-model.number="minutes" :disabled="!!busy">
              <option :value="15">近 15 分钟</option>
              <option :value="60">近 1 小时</option>
              <option :value="360">近 6 小时</option>
              <option :value="1440">近 24 小时</option>
            </select></label
          >
        </div>
        <div class="entry">
          <input
            v-if="mode === 'trace'"
            v-model="trace"
            aria-label="排查 Trace ID"
            maxlength="128"
            placeholder="输入完整 Trace ID"
            required
            :disabled="!!busy"
          />
          <textarea
            v-else
            v-model="symptom"
            aria-label="排查故障描述"
            rows="2"
            maxlength="500"
            placeholder="例如，订单回调超时，偶尔出现 504。请勿粘贴密码或原始日志。"
            :disabled="!!busy"
          />
          <button class="primary" :disabled="!!busy || !ready"><Search />开始排查</button>
        </div>
        <small v-if="mode === 'trace' && trace.trim() && !validTrace(trace.trim())" class="red"
          >请用字母或数字开头，仅支持字母、数字、点、下划线、冒号和短横线。</small
        >
        <small v-else
          >{{
            mode === 'symptom'
              ? '优先使用描述中标注的 Trace ID，否则匹配最多 500 条 Loki 日志，找到唯一编号后查询链路。'
              : '精确匹配当前环境的链路与日志。'
          }}查询成功的链路会保存到诊断历史。排查过程不调用模型。</small
        >
      </form>
      <div v-else-if="!dev.loading" class="row wrap">
        <small>先添加关联项目，再选择排查环境。</small
        ><button @click="$emit('projects')">管理项目</button>
      </div>
      <small v-if="sourceError" class="red">未能读取 SkyWalking 连接，开始排查时会重试。</small>
      <div v-if="busy" class="progress" role="status">{{ busy }}</div>
      <p v-if="error" role="alert" class="red">{{ error }}</p>
    </section>
    <template v-if="result">
      <section class="panel">
        <header class="wrap">
          <h2><ClipboardCheck />综合排查报告</h2>
          <div class="row wrap report-actions">
            <button @click="download(result)"><Download />导出 Markdown</button>
            <button @click="$emit('capture', markdown(result))"><BookPlus />存入知识库</button>
            <button @click="$emit('ask', modelDraft(result))"><Sparkles />AI 复核</button>
          </div>
        </header>
        <div class="row wrap meta">
          <b>{{ result.project }} · {{ result.stage }}</b>
          <small>{{ result.basis }} · {{ new Date(result.at).toLocaleString('zh-CN') }}</small>
          <code v-if="result.trace">{{ result.trace }}</code>
          <i /><small>{{ covered }} / 5 项已核对</small>
        </div>
        <div v-if="result.candidates.length" class="stack candidates">
          <b>匹配到多条链路，选择一条单独排查</b>
          <div class="row wrap">
            <button v-for="id in result.candidates" :key="id" @click="run(id)">
              {{ id }}<ArrowUpRight />
            </button>
          </div>
          <small>按日志时间列出最多 5 个候选编号。</small>
        </div>
        <div class="summary">
          <div>
            <h3><TextSearch />关键观察</h3>
            <ul>
              <li v-for="line in result.observations" :key="line">{{ line }}</li>
            </ul>
          </div>
          <div>
            <h3><ListChecks />建议核查</h3>
            <ol>
              <li v-for="line in result.actions" :key="line">{{ line }}</li>
            </ol>
          </div>
        </div>
        <small>时间接近或案例相似不能证明因果。导出和保存前请检查敏感内容。</small>
      </section>
      <section class="panel evidence">
        <h2><FileSearch />关联证据</h2>
        <article v-for="s in result.sections" :key="s.title">
          <div>
            <b>{{ s.title }}</b><small v-if="s.missing">资料不完整</small>
          </div>
          <div class="grow">
            <div>{{ s.summary }}</div>
            <p v-for="(line, i) in s.lines" :key="i">{{ line }}</p>
          </div>
          <button v-if="s.link" :disabled="pending" @click="$emit('open', s.link.origin, s.link.id)">
            查看{{ s.link.origin === 'trace' ? '链路报告' : '历史审查' }}<ArrowUpRight />
          </button>
        </article>
      </section>
    </template>
  </div>
</template>
<style scoped>
.investigation {
  container: investigation / inline-size;
  overflow-wrap: anywhere;
}
.tabs button {
  gap: 6px;
}
.scope,
.entry,
.summary {
  display: grid;
  grid-template-columns: minmax(0, 2fr) minmax(0, 1fr) minmax(0, 1fr);
  gap: 12px;
}
.scope label {
  min-width: 0;
}
.entry {
  grid-template-columns: minmax(0, 1fr) auto;
  align-items: end;
}
.entry button {
  min-height: 40px;
}
.progress,
.meta,
.summary > div,
.candidates {
  background: var(--soft);
  border-radius: 10px;
  padding: 14px;
}
.progress,
.meta {
  background: var(--tint);
  color: var(--blue);
}
.meta small {
  color: var(--text);
}
.summary {
  grid-template-columns: repeat(2, minmax(0, 1fr));
}
h3 {
  display: flex;
  align-items: center;
  gap: 7px;
  font-size: 14px;
  margin: 0;
}
h2 svg,
h3 svg {
  color: var(--blue);
}
ol,
ul {
  line-height: 1.8;
  color: var(--text);
  padding-left: 20px;
  margin: 8px 0 0;
}
article {
  border-top: 1px solid var(--line);
  padding-top: 16px;
  display: flex;
  gap: 16px;
  align-items: flex-start;
  line-height: 1.7;
}
article > div:first-child {
  width: 110px;
}
article small {
  display: block;
}
article p {
  color: var(--text);
  margin: 5px 0 0;
}
@container investigation (max-width:680px) {
  .report-actions {
    width: 100%;
  }
  .report-actions button {
    flex: 1;
    padding: 0 4px;
    gap: 3px;
    font-size: 13px;
  }
  .report-actions button:first-child {
    flex: 1.6;
  }
  .report-actions svg {
    display: none;
  }
  .scope {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
  .scope label:first-child {
    grid-column: 1/-1;
  }
  .summary,
  .entry {
    grid-template-columns: minmax(0, 1fr);
  }
  article {
    flex-direction: column;
    align-items: stretch;
    gap: 8px;
  }
  article > div:first-child {
    width: auto;
    display: flex;
    gap: 12px;
  }
  header > .grow {
    flex-basis: 100%;
  }
}
</style>
