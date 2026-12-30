<script setup lang="ts">
import { computed, onMounted, ref, shallowRef, watch } from 'vue'
import {
  Search,
  Logs,
  BookOpen,
  FileUp,
  SquarePen,
  Sparkles,
  Route,
  ChevronLeft,
  ChevronRight,
  ArrowLeft,
  Trash2,
  FileText,
} from '@lucide/vue'
import type { Development } from '../development'
import type { Workspace } from '../model'
import { api, ApiError, serverMode } from '../api'
import { stages, type Stage } from '../environments'
import {
  exception,
  parseLog,
  parseLocal,
  highlight,
  timeline,
  type SourceLine,
  type Incident,
  type IncidentTarget,
  type LogEntry,
} from '../logs'
import { mask } from '../assistant'
import IncidentBook from './IncidentBook.vue'

const props = defineProps<{ dev: Development; workspace: Workspace }>()
const emit = defineEmits<{
  capture: [item: Incident]
  investigate: [id: string, stage: string]
  trace: [id: string, stage: string]
  analyze: [text: string, target: IncidentTarget]
  message: [text: string]
}>()
const book = ref<InstanceType<typeof IncidentBook>>()
const records = ref(false)
const project = props.dev.selected || 'local'
const endpoint = 'projects/' + project + '/logs'
const enabled = ref<Stage[]>([])
const loading = ref(serverMode && !!props.dev.selected)
const configError = ref('')
const stage = ref<Stage>('TEST')
const online = ref(false)
const busy = ref(false)
const minutes = ref(60)
const remoteTerm = ref('')
const submitted = ref('')
const local = ref('')
const loaded = ref(false)
const limited = ref(false)
const error = ref('')
const rows = shallowRef<LogEntry[]>([])
const term = ref('')
const level = ref('')
const service = ref('')
const trace = ref('')
const selected = shallowRef<LogEntry>()
const page = ref(0)
const file = ref<HTMLInputElement>()
const detail = ref<HTMLElement>()
const scroll = ref<HTMLElement>()
const pageSize = 30
const services = computed(() => [...new Set(rows.value.map((r) => r.service).filter(Boolean))].sort())
const levels = computed(() => [...new Set(rows.value.map((r) => r.level))].sort())
const incidents = computed(
  () => (props.workspace.incidents || []).filter((r) => r.project === project).length,
)
const visible = computed(() => {
  if (trace.value) return timeline(rows.value, trace.value)
  const q = term.value.trim().toLowerCase()
  return rows.value.filter(
    (r) =>
      (!level.value || r.level === level.value) &&
      (!service.value || r.service === service.value) &&
      (!q ||
        r.text.toLowerCase().includes(q) ||
        r.message.toLowerCase().includes(q) ||
        r.service.toLowerCase().includes(q)),
  )
})
const start = computed(() => page.value * pageSize)
const subset = computed(() => visible.value.slice(start.value, start.value + pageSize))
const current = computed(() =>
  subset.value.includes(selected.value!) ? selected.value : subset.value[0],
)
const preview = computed(() => mask(current.value?.message || ''))
const failure = computed(() => exception(preview.value))
const needle = computed(() => trace.value || term.value.trim() || submitted.value)
const summary = computed(() => visible.value.filter((r) => r.level === 'ERROR').length)
const raw = ref(false)
watch([term, level, service, trace], () => {
  page.value = 0
  if (scroll.value) scroll.value.scrollTop = 0
  selected.value = undefined
})
watch(current, () => {
  raw.value = false
  if (detail.value) detail.value.querySelector('pre')?.scrollTo(0, 0)
})
function clear() {
  rows.value = []
  page.value = 0
  loaded.value = limited.value = false
  error.value =
    local.value =
    trace.value =
    term.value =
    service.value =
    level.value =
    submitted.value =
      ''
  selected.value = undefined
}
function switchSource(remote: boolean) {
  clear()
  online.value = remote
  remoteTerm.value = ''
  if (remote && !enabled.value.includes(stage.value)) stage.value = enabled.value[0]
}
onMounted(async () => {
  if (!loading.value) return
  try {
    const allowed = await api<Stage[]>(endpoint)
    enabled.value = stages.filter((s) => allowed.includes(s))
    if (enabled.value.length) switchSource(true)
  } catch (e) {
    configError.value = (e as Error).message
  } finally {
    loading.value = false
  }
})
async function search(id = '') {
  if (busy.value) return
  busy.value = true
  clear()
  if (id) remoteTerm.value = id
  try {
    const result = await api<{ lines: SourceLine[]; limited: boolean }>(endpoint, 'POST', {
      stage: stage.value,
      minutes: minutes.value,
      keyword: remoteTerm.value.trim(),
    })
    rows.value = result.lines.map((r) => parseLog(r.text, r.service, r.nanos))
    limited.value = result.limited
    submitted.value = remoteTerm.value.trim()
    trace.value = id
    loaded.value = true
  } catch (e) {
    error.value =
      e instanceof ApiError && e.status === 400
        ? '请检查时间范围和关键词，不能包含控制字符'
        : (e as Error).message
  } finally {
    busy.value = false
  }
}
function read() {
  try {
    const data = parseLocal(local.value)
    clear()
    rows.value = data
    loaded.value = true
  } catch (e) {
    error.value = (e as Error).message
  }
}
async function openFile() {
  const f = file.value?.files?.[0]
  if (!f || !file.value) return
  file.value.value = ''
  busy.value = true
  try {
    if (f.size > 2 * 1024 * 1024) throw Error('最多导入 2 MiB 文本')
    local.value = new TextDecoder('utf-8', { fatal: true }).decode(await f.arrayBuffer())
    read()
  } catch (e) {
    error.value = e instanceof TypeError ? '请选择 UTF-8 文本文件' : (e as Error).message
  } finally {
    busy.value = false
  }
}
function ask(row: LogEntry) {
  emit(
    'analyze',
    [stage.value, row.time, row.service, row.level, row.trace ? 'TraceId=' + row.trace : '']
      .filter(Boolean)
      .join(' ') +
      '\n' +
      row.message,
    { id: '', stage: stage.value, trace: row.trace },
  )
}
function review(item: Incident) {
  emit(
    'analyze',
    [item.stage, item.title, '排查过程：' + item.cause, '现有方案：' + item.solution].join('\n'),
    { id: item.id, stage: item.stage, trace: item.trace },
  )
}
function open(item: Incident) {
  records.value = true
  book.value?.open(item)
}
defineExpose({ open })
function choose(row: LogEntry) {
  selected.value = row
  if (window.innerWidth < 1000) detail.value?.scrollIntoView({ block: 'start' })
}
</script>

<template>
  <section class="stack center">
    <header class="wrap">
      <h2><Logs />日志中心</h2>
      <select
        v-if="dev.list.length"
        aria-label="日志项目"
        :value="dev.selected"
        :disabled="busy"
        @change="dev.choose(($event.target as HTMLSelectElement).value)"
      >
        <option v-for="p in dev.list" :key="p.id" :value="p.id">{{ p.name }}</option></select
      ><i />
      <div class="row wrap">
        <button :class="{ selected: !records }" @click="records = false"><Search />日志检索</button>
        <button :class="{ selected: records }" @click="records = true">
          <BookOpen />排查记录 ({{ incidents }})
        </button>
      </div>
    </header>
    <IncidentBook
      @capture="emit('capture', $event)"
      :show="records"
      ref="book"
      :workspace="workspace"
      :project="project"
      :stage="stage"
      @analyze="review"
      @message="emit('message', $event)"
    />
    <template v-if="!records">
      <section class="panel">
        <p v-if="loading">正在读取日志来源…</p>
        <template v-else>
          <header class="wrap">
            <div class="row wrap">
              <button
                v-if="enabled.length"
                :disabled="busy"
                :class="{ selected: online }"
                @click="!online && switchSource(true)"
              >
                Loki 查询
              </button>
              <button
                :disabled="busy"
                :class="{ selected: !online }"
                @click="online && switchSource(false)"
              >
                <FileText />本地导入
              </button>
              <select v-model="stage" aria-label="日志环境" :disabled="busy" @change="online && clear()">
                <option v-for="s in online ? enabled : stages" :key="s">{{ s }}</option>
              </select>
            </div>
            <button v-if="loaded" @click="clear"><Trash2 />清空结果</button>
          </header>
          <form v-if="online" class="row wrap" @submit.prevent="search()">
            <select aria-label="时间范围" v-model="minutes" :disabled="busy" @change="clear">
              <option :value="15">最近 15 分钟</option>
              <option :value="60">最近 1 小时</option>
              <option :value="360">最近 6 小时</option>
              <option :value="1440">最近 24 小时</option>
            </select>
            <input
              class="grow"
              type="search"
              :disabled="busy"
              v-model="remoteTerm"
              aria-label="查询关键词"
              maxlength="128"
              placeholder="关键词或 TraceId，区分大小写"
            />
            <button class="primary" :disabled="busy">
              <Search />{{ busy ? '查询中…' : '查询日志' }}
            </button>
          </form>
          <template v-else-if="!loaded">
            <p v-if="configError" role="alert">在线日志暂不可用 · {{ configError }}</p>
            <details v-else-if="serverMode && !enabled.length">
              <summary>如何接入在线日志？</summary>
              <p v-if="dev.selected">
                在服务端配置 LOKI_URL 和 LOKI_SOURCES。当前项目 ID 为 <code>{{ project }}</code>。
              </p>
              <p v-else>请先在开发中心创建项目。</p>
            </details>
            <textarea
              aria-label="本地日志"
              v-model="local"
              :disabled="busy"
              rows="8"
              spellcheck="false"
              placeholder="粘贴应用日志、Java 异常堆栈或每行一条的 JSON 日志"
            ></textarea>
            <footer>
              <small>仅在浏览器解析 · UTF-8 · 最多 2 MiB / 5000 条</small><i />
              <input
                ref="file"
                hidden
                type="file"
                accept=".log,.txt,.jsonl,.ndjson,.json,text/plain"
                @change="openFile"
              />
              <button :disabled="busy" @click="file?.click()"><FileUp />选择文件</button>
              <button class="primary" :disabled="busy || !local.trim()" @click="read">解析日志</button>
            </footer>
          </template>
          <p v-if="error" role="alert" class="red">{{ error }}</p>
          <small v-if="serverMode && enabled.length">项目 ID · {{ project }}</small>
        </template>
      </section>
      <template v-if="loaded">
        <div class="row wrap filter">
          <template v-if="trace">
            <button @click="trace = ''"><ArrowLeft />返回列表</button
            ><strong class="trace"><Route /> {{ trace }}</strong>
            <button v-if="online && submitted !== trace" @click="search(trace)">
              按 TraceId 重新查询
            </button>
          </template>
          <template v-else>
            <input
              type="search"
              v-model="term"
              class="grow"
              placeholder="在结果中查找关键词或 TraceId"
              aria-label="筛选日志"
              maxlength="128"
            />
            <select aria-label="日志服务" v-model="service">
              <option value="">全部服务</option>
              <option v-for="s in services" :key="s">{{ s }}</option>
            </select>
            <select aria-label="日志级别" v-model="level">
              <option value="">全部级别</option>
              <option v-for="l in levels" :key="l">{{ l }}</option>
            </select>
          </template>
        </div>
        <p v-if="limited">仅显示最近 500 条匹配日志，缩短时间范围或输入更具体的关键词可减少遗漏。</p>
        <div class="split">
          <section class="panel matches">
            <header class="wrap">
              <h2>{{ trace ? '链路时间线' : '检索结果' }} · {{ visible.length }}</h2>
              <small v-if="summary" class="red">{{ summary }} 条错误</small>
              <div class="row" v-if="visible.length > pageSize">
                <button aria-label="上一页" class="icon" :disabled="!page" @click="page--">
                  <ChevronLeft />
                </button>
                <small>{{ page + 1 }} / {{ Math.ceil(visible.length / pageSize) }}</small
                ><button
                  aria-label="下一页"
                  class="icon"
                  :disabled="start + pageSize >= visible.length"
                  @click="page++"
                >
                  <ChevronRight />
                </button>
              </div>
            </header>
            <small v-if="trace"
              >仅关联当前结果中的相同 TraceId ·
              {{ visible.every((r) => r.order) ? '按时间排序' : '时间缺失，保持原顺序' }}</small
            >
            <small v-else-if="online"
              >Loki · {{ stage }} · {{ submitted || '全部日志' }} · 已读取 {{ rows.length }} 条</small
            >
            <div ref="scroll" class="scroll" :key="page + '-' + trace">
              <button
                v-for="(r, i) in subset"
                :key="i"
                class="event"
                :class="{ selected: current === r }"
                @click="choose(r)"
              >
                <span class="row wrap"
                  ><b :data-level="r.level">{{ r.level }}</b
                  ><time>{{ r.time || '#' + (start + i + 1) }}</time
                  ><strong>{{ r.service }}</strong></span
                >
                <span class="brief"
                  ><template
                    v-for="(part, n) in highlight(mask(r.message.slice(0, 512)).slice(0, 240), needle)"
                    :key="n"
                    ><mark v-if="n % 2">{{ part }}</mark
                    ><template v-else>{{ part }}</template></template
                  ></span
                >
              </button>
            </div>
            <p v-if="!visible.length" class="empty">没有匹配的日志</p>
          </section>
          <section class="panel detail" ref="detail">
            <header class="wrap">
              <h2><FileText />事件详情</h2>
              <button v-if="current" class="plain" @click="raw = !raw">
                {{ raw ? '查看解析' : '查看原文' }}
              </button>
            </header>
            <template v-if="current">
              <div class="row wrap">
                <b :data-level="current.level">{{ current.level }}</b><strong>{{
                  current.service
                }}</strong
                ><time>{{ current.time }}</time>
              </div>
              <div v-if="current.trace" class="row wrap">
                <small>TraceId</small><code>{{ current.trace }}</code>
                <button v-if="!trace" class="plain" @click="trace = current.trace">
                  <Route />查看链路
                </button>
                <button v-if="serverMode" class="plain" @click="emit('trace', current.trace, stage)">
                  SkyWalking 诊断
                </button>
                <button
                  v-if="serverMode"
                  class="plain"
                  @click="emit('investigate', current.trace, stage)"
                >
                  智能排查
                </button>
              </div>
              <div class="cause" v-if="failure.root">
                <small>异常分析 · {{ failure.depth ? '最内层原因' : '异常信息' }}</small>
                <strong>{{ failure.root }}</strong><code v-if="failure.frame">{{ failure.frame }}</code>
              </div>
              <small v-if="raw">以下为未脱敏原文，请谨慎分享。</small>
              <small v-else-if="preview !== current.message"
                >已遮盖部分敏感字段，查看原文可显示完整内容。</small
              >
              <pre><template v-for="(part,n) in highlight(raw?current.text:preview,needle)" :key="n"><mark v-if="n%2">{{part}}</mark><template v-else>{{part}}</template></template></pre>
              <footer>
                <button @click="book?.create(current.trace)"><SquarePen />记录排查</button>
                <button class="primary" v-if="serverMode" @click="ask(current)">
                  <Sparkles />交给 AI 分析
                </button>
              </footer>
            </template>
            <p v-else class="empty">选择一条日志查看详情</p>
          </section>
        </div>
      </template>
    </template>
  </section>
</template>
<style scoped>
.center {
  min-width: 0;
  overflow-wrap: anywhere;
  container-type: inline-size;
}
.center select {
  max-width: 100%;
}
.grow {
  flex: 1 1 190px;
  max-width: 100%;
}
.filter select {
  max-width: min(260px, 100%);
}
.split {
  display: grid;
  grid-template-columns: minmax(0, 1.1fr) minmax(0, 1fr);
  gap: 16px;
  align-items: start;
}
.panel {
  gap: 14px;
}
.scroll {
  max-height: 59vh;
  overflow: auto;
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  gap: 4px;
}
.event {
  padding: 12px;
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  gap: 8px;
  text-align: left;
  justify-content: stretch;
  border: 1px solid transparent;
  border-bottom-color: var(--line);
  font-size: 13px;
}
.event.selected {
  border-color: var(--blue);
  background: var(--tint);
}
.brief {
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
  font-family: monospace;
  color: var(--text);
  line-height: 1.55;
}
b[data-level] {
  display: inline-block;
  border-radius: 5px;
  color: var(--blue);
  background: var(--sky);
  padding: 4px 7px;
  font: 600 12px monospace;
}
b[data-level='ERROR'] {
  color: var(--red);
  background: color-mix(in srgb, var(--red) 11%, transparent);
}
b[data-level='WARN'] {
  color: #8b5005;
  background: #ffefce;
}
.trace {
  color: var(--blue);
  min-width: 0;
}
.trace svg {
  vertical-align: middle;
}
time {
  color: var(--muted);
  font: 12px monospace;
}
.detail {
  scroll-margin-top: 72px;
}
pre,
textarea,
code {
  font:
    13px/1.7 ui-monospace,
    Consolas,
    monospace;
}
pre {
  margin: 0;
  white-space: pre-wrap;
  overflow: auto;
  max-height: 40vh;
  background: var(--soft);
  border-radius: 9px;
  padding: 15px;
}
mark {
  color: #553800;
  background: #ffdf80;
  border-radius: 2px;
}
.cause {
  display: grid;
  gap: 6px;
  padding: 12px;
  background: color-mix(in srgb, var(--red) 7%, transparent);
  border-radius: 8px;
  max-height: 170px;
  overflow: auto;
  line-height: 1.6;
}
.cause small {
  color: var(--red);
}
summary {
  cursor: pointer;
  color: var(--blue);
}
details p {
  margin-top: 10px;
}
@container (max-width:790px) {
  .split {
    grid-template-columns: minmax(0, 1fr);
  }
  .scroll {
    max-height: 36vh;
  }
}
</style>
