<script setup lang="ts">
import { computed, ref, onMounted, watch } from 'vue'
import {
  Settings2,
  LayoutList,
  FileSearch,
  Stethoscope,
  GitPullRequest,
  Route,
  History,
  Sparkles,
  Trash2,
  BookPlus,
  ShieldCheck,
  RefreshCw,
  FileText,
} from '@lucide/vue'
import { api, ApiError } from '../api'
import { duration, shortDate, statuses, type Development } from '../development'
import { preview, type Report, type Entry, type ModelSettings, type Source } from '../diagnostics'
import type { ReviewTarget } from '../reviews'
import type { Workspace } from '../model'
import Investigation from './Investigation.vue'
import DiagnosticCenter from './DiagnosticCenter.vue'
import TraceCenter from './TraceCenter.vue'
import type { TraceTarget, TraceReport } from '../traces'
import CodeReviews from './CodeReviews.vue'
import ModelDialog from './ModelSettings.vue'
import DiagnosticWatch from './DiagnosticWatch.vue'
import SimilarFailures from './SimilarFailures.vue'
import Modal from './Modal.vue'
const props = defineProps<{
  workspace: Workspace
  investigationTarget?: TraceTarget
  dev: Development
  target?: Source
  reportId?: string
  traceTarget?: TraceTarget
  reviewTarget?: ReviewTarget
}>()
defineEmits<{
  captureInvestigation: [text: string]
  askInvestigation: [text: string]
  captureTrace: [report: TraceReport]
  askTrace: [text: string]
  capture: [report: Report]
  ask: [text: string]
  projects: []
  jenkins: []
}>()
type Mode = 'build' | 'review' | 'trace' | 'center' | 'investigation'
const mode = ref<Mode>(
  props.investigationTarget
    ? 'investigation'
    : props.traceTarget
      ? 'trace'
      : props.reviewTarget
        ? 'review'
        : 'build',
)
const visited = ref(new Set<Mode>([mode.value]))
function show(next: Mode) {
  visited.value.add(next)
  mode.value = next
}
const reviewView = ref<InstanceType<typeof CodeReviews>>()
const traceView = ref<InstanceType<typeof TraceCenter>>()
const initialTrace = ref('')
const initialReview = ref('')
function goReport(origin: string, id: string) {
  window.scrollTo(0, 0)
  if (origin === 'trace') {
    if (traceView.value) traceView.value.open(id)
    else initialTrace.value = id
    show('trace')
  } else if (origin === 'review') {
    if (reviewView.value) reviewView.value.read(id)
    else initialReview.value = id
    show('review')
  } else {
    show('build')
    void work('读取报告…', async () => {
      report.value = undefined
      await open(id)
    })
  }
}
const history = ref<Entry[]>([]),
  offset = ref(0),
  report = ref<Report>(),
  settings = ref<ModelSettings>(),
  editing = ref(false)
const busy = ref(''),
  error = ref(''),
  modelError = ref(''),
  draft = ref(''),
  reviewing = ref(false),
  number = ref<number | string>('')
const entry = computed(() => report.value?.entry)
const analysis = computed(() => report.value?.analysis)
const project = computed(() => props.dev.project)
const projects = computed(() => props.dev.list.filter((p) => p.jobPath))
const previous = computed(() => analysis.value?.previous)
const source = computed(() =>
  project.value?.jobPath && Number.isInteger(number.value) && +number.value > 0
    ? { projectId: project.value.id, revision: project.value.revision, number: +number.value }
    : undefined,
)
watch(
  () => props.dev.selected,
  () => (number.value = ''),
)
watch(
  () => props.dev.alerts,
  (alerts) => {
    if (!number.value && alerts.length) number.value = alerts[0].number
  },
  { immediate: true },
)
function saved(value: ModelSettings) {
  settings.value = value
  editing.value = false
}
async function loadSettings() {
  modelError.value = ''
  try {
    settings.value = await api('assistant/settings')
  } catch (e) {
    modelError.value = (e as Error).message
  }
}
async function work(message: string, fn: () => Promise<void>) {
  if (busy.value) return
  busy.value = message
  error.value = ''
  try {
    await fn()
  } catch (e) {
    error.value =
      e instanceof ApiError && e.status === 409
        ? '构建状态或连接配置发生变化，请刷新后核对。'
        : (e as Error).message
  } finally {
    busy.value = ''
  }
}
async function list(start = 0): Promise<void> {
  const items = await api<Entry[]>('diagnostics?offset=' + start)
  if (!items.length && start > 0) return await list(start - 30)
  history.value = items
  offset.value = start
}
async function open(id: string) {
  report.value = await api('diagnostics/' + id)
}
function diagnose(input?: Source) {
  if (!input) return
  void work('正在读取 Jenkins 日志并分析…', async () => {
    report.value = undefined
    try {
      report.value = await api<Report>('diagnostics', 'POST', input, 105000)
    } finally {
      await list()
    }
  })
}
function remove() {
  const id = entry.value?.id
  if (!id || !confirm('删除本地报告及 AI 复核结果？Jenkins 上的构建不会受影响。')) return
  void work('删除中…', async () => {
    await api('diagnostics/' + id, 'DELETE')
    report.value = undefined
    await list(offset.value)
  })
}
function review() {
  if (!report.value) return
  draft.value = preview(report.value)
  reviewing.value = true
  error.value = ''
}
function send() {
  const id = entry.value?.id
  if (!id || !settings.value?.enabled) return
  const input = { text: draft.value, revision: settings.value.revision, confirmed: true }
  void work('正在请求模型…', async () => {
    report.value = await api<Report>('diagnostics/' + id + '/ai', 'POST', input, 100000)
    reviewing.value = false
    draft.value = ''
    await list(offset.value)
  })
}
onMounted(() => {
  void loadSettings()
  if (props.target) {
    if ('number' in props.target) number.value = props.target.number
    diagnose(props.target)
  } else
    void work('读取历史…', async () => {
      await list()
      if (props.reportId) {
        try {
          await open(props.reportId)
        } catch (e) {
          if (e instanceof ApiError && e.status === 404)
            throw new Error('该诊断报告已删除，可从历史中选择其他报告。')
          throw e
        }
      } else if (history.value[0]) await open(history.value[0].id)
    })
})
</script>
<template>
  <section class="stack research">
    <div class="panel research-nav">
      <div class="row wrap">
        <div class="tabs">
          <button
            :class="{ selected: mode === 'build' }"
            :aria-pressed="mode === 'build'"
            @click="show('build')"
          >
            <Stethoscope />构建诊断
          </button>
          <button
            :class="{ selected: mode === 'review' }"
            :aria-pressed="mode === 'review'"
            @click="show('review')"
          >
            <GitPullRequest />代码审查
          </button>
          <button
            :class="{ selected: mode === 'trace' }"
            :aria-pressed="mode === 'trace'"
            @click="show('trace')"
          >
            <Route />链路诊断
          </button>
          <button
            :class="{ selected: mode === 'center' }"
            :aria-pressed="mode === 'center'"
            @click="show('center')"
          >
            <LayoutList />诊断中心
          </button>
          <button
            :class="{ selected: mode === 'investigation' }"
            :aria-pressed="mode === 'investigation'"
            @click="show('investigation')"
          >
            <FileSearch />智能排查
          </button>
        </div>
        <i />
        <button v-if="modelError" @click="loadSettings">重试读取模型</button>
        <button
          v-else
          class="models"
          aria-label="模型设置"
          title="模型设置"
          :disabled="!settings || !!busy"
          @click="editing = true"
        >
          <Settings2 /><span>模型设置</span>
        </button>
      </div>
      <p class="red" v-if="modelError">{{ modelError }}</p>
    </div>
    <Investigation
      v-if="visited.has('investigation')"
      :active="mode === 'investigation'"
      :target="investigationTarget"
      :dev="dev"
      :workspace="workspace"
      :pending="!!(busy || reviewView?.busy || traceView?.busy)"
      @open="goReport"
      @capture="$emit('captureInvestigation', $event)"
      @ask="$emit('askInvestigation', $event)"
      @projects="$emit('projects')"
    />
    <DiagnosticCenter
      :active="mode === 'center'"
      :pending="!!(busy || reviewView?.busy || traceView?.busy)"
      @open="goReport"
    />
    <TraceCenter
      ref="traceView"
      :initial-id="initialTrace"
      v-if="visited.has('trace')"
      v-show="mode === 'trace'"
      :dev="dev"
      :target="traceTarget"
      @ask="$emit('askTrace', $event)"
      @capture="$emit('captureTrace', $event)"
      @projects="$emit('projects')"
    />
    <CodeReviews
      ref="reviewView"
      :initial-id="initialReview"
      v-if="visited.has('review')"
      v-show="mode === 'review'"
      :dev="dev"
      :target="reviewTarget"
      @ask="$emit('ask', $event)"
      @projects="$emit('projects')"
    />
    <div v-show="mode === 'build'" class="stack">
      <div class="panel">
        <div class="row wrap">
          <div class="grow">
            <h2 class="row"><Stethoscope /> Jenkins 构建诊断</h2>
            <small>默认在工作台内分析，确认后才会调用模型。</small>
          </div>
          <DiagnosticWatch
            :projects="projects"
            :selected="dev.selected"
            :ready="dev.connections.jenkins"
          />
        </div>
        <div class="picker" v-if="dev.connections.jenkins && projects.length">
          <label
            >关联项目<select
              :value="dev.selected"
              :disabled="!!busy"
              @change="dev.choose(($event.target as HTMLSelectElement).value)"
            >
              <option v-if="!project?.jobPath" disabled :value="dev.selected">选择项目</option>
              <option v-for="p in projects" :key="p.id" :value="p.id">
                {{ p.name }} · {{ p.jobPath }}
              </option>
            </select></label
          >
          <label
            >构建编号<input
              v-model.number="number"
              type="number"
              min="1"
              placeholder="失败或不稳定的构建"
              :disabled="!!busy"
          /></label>
          <button class="primary" :disabled="!!busy || !source" @click="diagnose(source)">
            本地诊断
          </button>
        </div>
        <div class="row wrap" v-if="dev.connections.jenkins && dev.alerts.length">
          <small>近期异常</small>
          <button
            v-for="b in dev.alerts.slice(0, 5)"
            :class="{ selected: number === b.number }"
            :key="b.number"
            :disabled="!!busy"
            @click="number = b.number"
          >
            #{{ b.number }} · {{ statuses[b.result] }}
          </button>
        </div>
        <div v-else-if="!dev.loading && !dev.connections.jenkins" class="row wrap">
          <small>配置 Jenkins 后可读取构建日志。</small
          ><button @click="$emit('jenkins')">连接 Jenkins</button>
        </div>
        <div v-else-if="!dev.loading && !projects.length" class="row wrap">
          <small>在开发中心关联 Jenkins 任务，或从构建历史直接诊断。</small
          ><button @click="$emit('projects')">关联项目</button>
        </div>
      </div>
      <p v-if="busy" role="status">{{ busy }}</p>
      <p v-if="error && !reviewing" role="alert" class="red">{{ error }}</p>
      <div class="columns">
        <article class="panel">
          <template v-if="entry && analysis && report">
            <div class="row wrap">
              <small class="grow"
                >{{ entry.job }} #{{ entry.number }} · {{ statuses[analysis.result] }} ·
                {{ shortDate(entry.at) }} {{ entry.automatic ? '自动生成' : '生成' }}</small
              >
              <button :disabled="!!busy" @click="$emit('capture', report)">
                <BookPlus />保存到知识库
              </button>
              <button class="icon" aria-label="删除报告" :disabled="!!busy" @click="remove">
                <Trash2 />
              </button>
            </div>
            <h2>{{ entry.category }}</h2>
            <div class="comparison">
              <div>
                <small>本次 #{{ entry.number }}</small
                ><b>{{ duration(analysis.duration) }}</b>
              </div>
              <div v-if="previous">
                <small>上次成功 #{{ previous.number }} · {{ shortDate(previous.timestamp) }}</small
                ><b>{{ duration(previous.duration) }}</b>
              </div>
              <small v-else>最近 50 次构建中未取得更早的成功记录</small>
            </div>
            <h3>日志证据</h3>
            <p v-if="analysis.partial" class="red">仅分析了部分日志，请结合完整控制台核实。</p>
            <div v-if="analysis.evidence.length" class="evidence">
              <code v-for="item in analysis.evidence" :key="item.line"
                ><span>L{{ item.line }}</span
                >{{ item.text }}</code
              >
            </div>
            <small>{{ analysis.guidance.unknown }}</small>
            <div>
              <h3>建议排查</h3>
              <p>{{ analysis.guidance.fix }}</p>
            </div>
            <div>
              <h3>验证步骤</h3>
              <p>{{ analysis.guidance.verification }}</p>
            </div>
            <hr />
            <div class="row wrap">
              <div class="grow">
                <h3 class="row"><Sparkles />AI 复核</h3>
                <small>{{ settings?.enabled ? settings.model : '可选，配置模型后使用' }}</small>
              </div>
              <button v-if="settings?.enabled" :disabled="!!busy" @click="review">
                {{ report.answer ? '重新复核' : '预览并复核' }}
              </button>
              <button v-else :disabled="!settings || !!busy" @click="editing = true">配置模型</button>
            </div>
            <div v-if="report.answer" class="supplement">
              <small>{{ entry.model }} · 模型建议，请核实</small>
              <p>{{ report.answer }}</p>
            </div>
            <SimilarFailures
              v-if="analysis.evidence.length"
              :id="entry.id"
              @capture="$emit('capture', $event)"
            />
          </template>
          <div v-else class="welcome">
            <FileText />
            <h2>{{ busy ? '正在准备报告' : '选择一次异常构建' }}</h2>
            <p>诊断报告将列出日志证据、排查建议和验证步骤。</p>
          </div>
        </article>
        <div class="panel timeline">
          <div class="row">
            <h2 class="row grow"><History />诊断历史</h2>
            <button
              class="icon"
              aria-label="刷新报告"
              :disabled="!!busy"
              @click="work('读取历史…', () => list())"
            >
              <RefreshCw />
            </button>
          </div>
          <small v-if="!history.length">还没有诊断报告</small>
          <button
            v-for="item in history"
            :key="item.id"
            class="item"
            :disabled="!!busy"
            :class="{ selected: item.id === entry?.id }"
            @click="work('读取报告…', () => open(item.id))"
          >
            <b>{{ item.job }} #{{ item.number }}</b>
            <span>{{ item.category }}</span><small
              >{{ shortDate(item.at) }} · {{ item.automatic ? '自动诊断' : '本地诊断'
              }}{{ item.model ? ' · 已复核' : '' }}</small
            >
          </button>
          <div class="row wrap" v-if="offset || history.length === 30">
            <button :disabled="!offset || !!busy" @click="work('读取历史…', () => list(offset - 30))">
              上一页</button
            ><i /><button
              :disabled="history.length < 30 || !!busy"
              @click="work('读取历史…', () => list(offset + 30))"
            >
              下一页
            </button>
          </div>
        </div>
      </div>
    </div>
  </section>
  <ModelDialog v-if="editing && settings" :settings="settings" @close="editing = false" @saved="saved" />
  <Modal v-if="reviewing && settings" title="复核发送内容" @close="!busy && (reviewing = false)">
    <div class="row">
      <ShieldCheck /><b class="grow">{{ settings.model }} · {{ settings.url }}</b>
    </div>
    <p>
      请移除内部地址、密钥及业务数据。仅发送下方资料和固定诊断指令。回复将保存到报告中，覆盖上一次复核。
    </p>
    <label>发送资料<textarea v-model="draft" rows="11" maxlength="12000" :disabled="!!busy" /></label>
    <p v-if="error" class="red" role="alert">{{ error }}</p>
    <footer>
      <button :disabled="!!busy" @click="reviewing = false">取消</button
      ><button class="primary" :disabled="!!busy || !draft.trim()" @click="send">
        {{ busy || '确认发送' }}
      </button>
    </footer>
  </Modal>
</template>
<style scoped src="../research.css"></style>
<style scoped>
.research-nav {
  padding: 10px 16px;
}
.research-nav .tabs button {
  gap: 7px;
}
@media (max-width: 460px) {
  .research-nav .tabs button svg {
    display: none;
  }
  .research-nav .tabs button {
    padding: 0 3px;
  }
  .research-nav.panel {
    padding: 8px;
  }
}
@container (max-width: 690px) {
  .research-nav .tabs {
    display: grid;
    grid-template-columns: repeat(2, minmax(0, 1fr));
    flex: 1;
  }
  .research-nav .tabs button:last-child {
    grid-column: 1/-1;
  }
  .research-nav .models span,
  .research-nav i {
    display: none;
  }
}
@media (max-width: 520px) {
  .research-nav .tabs button {
    padding: 0 6px;
    font-size: 13px;
    gap: 4px;
  }
  .research-nav .models {
    padding: 0 9px;
  }
  .research-nav .models span,
  .research-nav i {
    display: none;
  }
  .research-nav .row {
    justify-content: space-between;
    gap: 4px;
  }
}
.evidence {
  background: #142138;
  color: #e6efff;
  border-radius: 10px;
  padding: 14px;
}
code {
  display: flex;
  gap: 14px;
  line-height: 1.75;
  white-space: pre-wrap;
  word-break: break-word;
}
code span {
  color: #93b6ec;
  flex: none;
}
.supplement {
  border-left: 3px solid var(--blue);
  padding: 10px 16px;
  white-space: pre-wrap;
}
</style>
