<script setup lang="ts">
import { computed, ref, onMounted, nextTick } from 'vue'
import {
  Route,
  History,
  BookPlus,
  Sparkles,
  Settings2,
  Plus,
  Upload,
  Search,
  Trash2,
  AlertTriangle,
  Activity,
} from '@lucide/vue'
import { api, ApiError } from '../api'
import { shortDate, type Development } from '../development'
import {
  findings,
  evidence,
  kind,
  ms,
  type TraceEntry,
  type TraceReport,
  type TraceSource,
  type TraceTarget,
  type Span,
} from '../traces'
import Modal from './Modal.vue'
import TraceEvidence from './TraceEvidence.vue'
import TraceSettings from './TraceSettings.vue'
const props = defineProps<{ dev: Development; target?: TraceTarget; initialId?: string }>()
defineEmits<{ ask: [text: string]; capture: [report: TraceReport]; projects: [] }>()
const withLogs = ref(true),
  baselineDays = ref(1)
const sources = ref<TraceSource[]>([]),
  sourceId = ref(''),
  trace = ref(props.target?.traceId || '')
const history = ref<TraceEntry[]>([]),
  offset = ref(0),
  report = ref<TraceReport>()
const busy = ref(''),
  error = ref(''),
  editing = ref(false),
  adding = ref(false),
  importing = ref(false),
  raw = ref('')
const service = ref(''),
  onlyErrors = ref(false),
  selected = ref(0)
const source = computed(() => sources.value.find((s) => s.id === sourceId.value))
const entry = computed(() => report.value?.entry),
  summary = computed(() => report.value?.summary)
const spans = computed(() => summary.value?.spans || [])
const services = computed(() => [...new Set(spans.value.map((s) => s.service))])
const visible = computed(() =>
  spans.value.filter(
    (s) => (!service.value || s.service === service.value) && (!onlyErrors.value || s.error),
  ),
)
const active = computed(() => visible.value.find((s) => s.no === selected.value) || visible.value[0])
const children = computed(() =>
  spans.value.filter((s) => active.value && s.parents.includes(active.value.no)),
)
const result = computed(() => report.value && findings(report.value))
const valid = computed(() => /^[A-Za-z0-9][A-Za-z0-9._:-]{0,127}$/.test(trace.value.trim()))
function name(s: TraceSource) {
  return (props.dev.list.find((p) => p.id === s.projectId)?.name || '项目') + ' · ' + s.environment
}
function edit(create: boolean) {
  adding.value = create
  editing.value = true
}
const waterfall = ref<HTMLElement>()
function reveal() {
  void nextTick(() => {
    const el = waterfall.value
    const row = el?.querySelector<HTMLElement>('.span-row.selected')
    if (!row || !el) return
    const top = row.getBoundingClientRect().top - el.getBoundingClientRect().top
    if (top < 0 || top + row.offsetHeight > el.clientHeight)
      el.scrollTop += top - (el.clientHeight - row.offsetHeight) / 2
  })
}
function jump(no: number) {
  if (!visible.value.some((s) => s.no === no)) {
    service.value = ''
    onlyErrors.value = false
  }
  selected.value = no
  reveal()
}
function jumpFromEvidence(no: number) {
  jump(no)
  void nextTick(() => waterfall.value?.querySelector<HTMLElement>('.span-row.selected')?.focus())
}
function show(data: TraceReport) {
  report.value = data
  service.value = ''
  onlyErrors.value = false
  selected.value = result.value?.focus?.no || result.value?.slow?.no || 1
  reveal()
}
function bar(s: Span) {
  const range = summary.value?.elapsed || 1
  return {
    left: Math.min(99, (100 * s.offset) / range) + '%',
    width: Math.max(0, (100 * (s.duration || 0)) / range) + '%',
  }
}
async function work(hint: string, run: () => Promise<void>) {
  if (busy.value) return
  busy.value = hint
  error.value = ''
  try {
    await run()
  } catch (e) {
    const messages: Record<number, string> = {
      400: '请检查 Trace ID 或 JSON 格式，导入文件只能包含一条链路。',
      404: importing.value
        ? '文件中没有可用节点，请检查节点的服务名、时间和编号。'
        : '未找到可用记录，请核对 Trace ID、环境和服务范围。',
      409: '连接已更新，请刷新工作台再查询。',
      412: '令牌无法解密，请编辑连接并重新填写。',
      413: importing.value ? '导入文件最大为 1 MiB。' : '上游响应过大，请在 SkyWalking 查看。',
      422: '请核对 SkyWalking 内网地址。',
      502: '无法读取链路，请尝试测试连接并检查 GraphQL 响应。',
    }
    error.value = (e instanceof ApiError && messages[e.status]) || (e as Error).message
  } finally {
    busy.value = ''
  }
}
async function list(start = 0): Promise<void> {
  const items = await api<TraceEntry[]>('traces?offset=' + start)
  if (!items.length && start > 0) return list(start - 30)
  history.value = items
  offset.value = start
}
function refresh(preferred?: TraceSource, initialId?: string) {
  editing.value = false
  void work('读取连接和历史…', async () => {
    sources.value = await api('traces/sources')
    const project = props.target?.project || props.dev.selected
    const options = sources.value.filter((s) => s.projectId === project)
    const pick =
      preferred ||
      (props.target
        ? options.find((s) => s.environment.toUpperCase() === props.target!.stage)
        : options[0] || sources.value[0])
    sourceId.value = pick?.id || ''
    await list()
    const id = initialId || (!props.target && !report.value && history.value[0]?.id)
    if (id) show(await api<TraceReport>('traces/' + id))
  })
}
function query() {
  const s = source.value
  if (!s || !valid.value) return
  void work('正在查询 SkyWalking…', async () => {
    report.value = undefined
    show(
      await api<TraceReport>(
        'traces/query',
        'POST',
        {
          sourceId: s.id,
          revision: s.revision,
          traceId: trace.value.trim(),
          logs: withLogs.value,
          baselineDays: baselineDays.value,
        },
        42000,
      ),
    )
    await list()
  })
}
function closeImport() {
  importing.value = false
  raw.value = ''
  error.value = ''
}
function readFile(event: Event) {
  const file = (event.target as HTMLInputElement).files?.[0]
  if (!file) return
  void work('读取文件…', async () => {
    raw.value = ''
    if (file.size > 1048576) throw new Error('导入文件最大为 1 MiB。')
    raw.value = await file.text()
  })
}
function replay() {
  void work('分析中…', async () => {
    const blob = new Blob([raw.value], { type: 'application/json' })
    if (blob.size > 1048576) throw new Error('导入文件最大为 1 MiB。')
    show(await api<TraceReport>('traces/import', 'POST', blob))
    closeImport()
    await list()
  })
}
function open(id: string) {
  void work('读取报告…', async () => show(await api<TraceReport>('traces/' + id)))
}
function remove() {
  const id = entry.value?.id
  if (!id || !confirm('删除这份链路报告？SkyWalking 原始记录和知识条目会保留。')) return
  void work('删除中…', async () => {
    await api('traces/' + id, 'DELETE')
    report.value = undefined
    await list(offset.value)
  })
}
defineExpose({ busy, open })
onMounted(() => refresh(undefined, props.initialId))
function openImport() {
  error.value = ''
  importing.value = true
}
</script>
<template>
  <section class="stack research">
    <div class="panel stack">
      <div class="row wrap trace-heading">
        <div class="grow">
          <h2 class="row"><Route /> SkyWalking 链路诊断</h2>
          <small>按 Trace ID 查询，或导入单条链路的 JSON 响应。</small>
        </div>
        <button :disabled="!!busy" @click="openImport"><Upload />导入链路</button>
        <button v-if="dev.list.length" :disabled="!!busy" @click="edit(true)"><Plus />添加连接</button>
        <button v-else @click="$emit('projects')">关联项目</button>
      </div>
      <div class="picker trace-picker">
        <label
          >项目与环境<select
            v-model="sourceId"
            aria-label="项目与环境"
            :disabled="!!busy || !sources.length"
          >
            <option value="" disabled>{{ sources.length ? '请选择连接' : '尚未添加连接' }}</option>
            <option v-for="s in sources" :key="s.id" :value="s.id">{{ name(s) }}</option>
          </select></label
        >
        <label
          >Trace ID<input
            v-model.trim="trace"
            aria-label="Trace ID"
            placeholder="输入链路标识"
            autocomplete="off"
            :disabled="!!busy"
            @keyup.enter="query"
        /></label>
        <button class="primary" :disabled="!!busy || !source || !valid" @click="query">
          <Search />查询链路
        </button>
      </div>
      <div v-if="source" class="row wrap">
        <small class="grow">服务范围 · {{ source.services.join('、') }}</small
        ><button class="plain" :disabled="!!busy" @click="edit(false)"><Settings2 />编辑连接</button>
      </div>
      <small v-else-if="target"
        >已带入日志里的 Trace ID，请核对 {{ target.stage }} 环境的连接后再查询。</small
      >
      <div class="row wrap extra-options" v-if="source">
        <label class="check"
          ><input type="checkbox" v-model="withLogs" :disabled="!!busy" />关联应用日志</label
        >
        <label class="row"
          >性能基线<select v-model.number="baselineDays" :disabled="!!busy" aria-label="性能基线">
            <option :value="1">前一天同期</option>
            <option :value="7">上周同期</option>
            <option :value="0">不查询</option>
          </select></label
        >
        <small>自动匹配发布管理中的同环境记录</small>
      </div>
      <small v-if="trace && !valid" class="red"
        >Trace ID 应以字母或数字开头，支持点、冒号、下划线和短横线，最多 128 字符。</small
      >
    </div>
    <div class="row wrap" v-if="error && !importing">
      <p role="alert" class="red">{{ error }}</p>
      <button @click="refresh()">刷新连接</button>
    </div>
    <small v-if="busy && !importing" role="status">{{ busy }}</small>
    <div class="columns">
      <article class="panel stack">
        <template v-if="entry && report && summary && result">
          <div class="row wrap trace-heading">
            <div class="grow">
              <small>{{ entry.name }} · {{ shortDate(entry.at) }} 生成</small>
              <h2>{{ entry.traceId }}</h2>
            </div>
            <button @click="$emit('ask', evidence(report))"><Sparkles />AI 分析</button>
            <button @click="$emit('capture', report)"><BookPlus />保存到知识库</button>
            <button class="icon" :disabled="!!busy" aria-label="删除链路报告" @click="remove">
              <Trash2 />
            </button>
          </div>
          <div class="comparison metrics">
            <div>
              可见耗时<b>{{ ms(summary.elapsed) }}</b>
            </div>
            <div>
              服务<b>{{ summary.services }}</b>
            </div>
            <div>
              调用节点<b>{{ spans.length }}</b>
            </div>
            <div>
              异常节点<b :class="{ red: summary.errors }">{{ summary.errors }}</b>
            </div>
          </div>
          <div>
            <h3 class="row"><Activity />排查建议</h3>
            <p>{{ result.notes.join(' ') }}</p>
            <small v-if="summary.warnings.length" class="red">{{ summary.warnings.join(' ') }}</small>
          </div>
          <div class="row wrap">
            <h3 class="grow">调用时间图</h3>
            <select class="filter" aria-label="按服务筛选" v-model="service">
              <option value="">全部服务</option>
              <option v-for="s in services" :key="s">{{ s }}</option>
            </select>
            <label class="check"><input type="checkbox" v-model="onlyErrors" />仅异常</label>
          </div>
          <div class="waterfall" ref="waterfall">
            <button
              class="span-row"
              v-for="s in visible"
              :key="s.no"
              :aria-pressed="s.no === active?.no"
              :aria-label="'查看节点 ' + s.no"
              :class="{ selected: active?.no === s.no, failed: s.error }"
              @click="jump(s.no)"
            >
              <span class="label"
                ><b><AlertTriangle v-if="s.error" />#{{ s.no }} · {{ s.service }}</b
                ><small>{{ s.operation }}</small></span
              >
              <span class="track"
                ><span :style="bar(s)" :class="{ unknown: s.duration === null }"></span
              ></span>
              <span class="time">{{ ms(s.duration) }}</span>
            </button>
            <small v-if="!visible.length">没有符合条件的调用节点。</small>
          </div>
          <div class="detail" v-if="active">
            <div class="row wrap">
              <strong class="grow">#{{ active.no }} · {{ active.service }}</strong>
              <b :class="{ red: active.error }">{{
                active.error === null ? '状态未知' : active.error ? '异常' : '未标记异常'
              }}</b>
            </div>
            <p>{{ active.operation }}</p>
            <small>{{ kind(active) }} · 开始 +{{ ms(active.offset) }} · {{ ms(active.duration) }}</small>
            <div class="row wrap" v-if="active.parents.length || children.length || active.incomplete">
              <button v-for="n in active.parents" :key="'p' + n" @click="jump(n)">上游 #{{ n }}</button>
              <button v-for="s in children" :key="s.no" @click="jump(s.no)">下游 #{{ s.no }}</button>
              <small v-if="active.incomplete">部分上游不可见</small>
            </div>
          </div>
          <small
            >起点 {{ new Date(summary.start).toLocaleString() }} ·
            耗时包含子调用，重叠时间不可相加。分析结果需结合实际日志核实。</small
          >
          <TraceEvidence
            v-if="summary.context"
            :key="entry.id"
            :context="summary.context"
            :start="summary.start"
            @jump="jumpFromEvidence"
          />
          <small v-else-if="!entry.imported"
            >此报告生成时未采集关联信息，重新查询可获取日志、性能基线和发布记录。</small
          >
        </template>
        <div v-else class="welcome">
          <Route />
          <h2>从一条请求开始排查</h2>
          <p>查询后可查看服务间的调用顺序、耗时和异常位置。</p>
        </div>
      </article>
      <div class="panel stack timeline">
        <h2 class="row"><History />链路历史</h2>
        <small v-if="!history.length">还没有链路报告</small>
        <button
          v-for="item in history"
          :key="item.id"
          class="item"
          :class="{ selected: item.id === entry?.id }"
          :disabled="!!busy"
          @click="open(item.id)"
        >
          <b>{{ item.traceId }}</b><span>{{ item.name }}</span
          ><small>{{ shortDate(item.at) }} · {{ ms(item.elapsed) }} · {{ item.errors }} 个异常</small>
        </button>
        <div class="row wrap" v-if="offset || history.length === 30">
          <button :disabled="!!busy || !offset" @click="work('读取历史…', () => list(offset - 30))">
            上一页</button
          ><i />
          <button
            :disabled="!!busy || history.length < 30"
            @click="work('读取历史…', () => list(offset + 30))"
          >
            下一页
          </button>
        </div>
      </div>
    </div>
    <TraceSettings
      v-if="editing"
      :projects="dev.list"
      :selected="target?.project || dev.selected"
      :stage="target?.stage"
      :source="adding ? undefined : source"
      @close="editing = false"
      @saved="refresh"
    />
    <Modal v-if="importing" title="导入链路" @close="!busy && closeImport()">
      <p>
        选择或粘贴 SkyWalking 的 JSON 响应，需包含 data.queryTrace.spans 或 spans，最大 1
        MiB。可一并导入同一响应中的 queryLogs 和前一天同期的接口指标。
      </p>
      <label
        >选择文件<input
          type="file"
          accept=".json,application/json"
          @change="readFile"
          :disabled="!!busy"
      /></label>
      <label>链路 JSON<textarea rows="9" v-model="raw" :disabled="!!busy" maxlength="1048576" /></label>
      <small>请先清除敏感内容。原文提交到工作台服务器解析，只保存节点摘要，不会自动发送给模型。</small>
      <p class="red" role="alert" v-if="error">{{ error }}</p>
      <footer>
        <button :disabled="!!busy" @click="closeImport">取消</button
        ><button class="primary" :disabled="!!busy || !raw.trim()" @click="replay">确认导入</button>
      </footer>
    </Modal>
  </section>
</template>
<style scoped src="../research.css"></style>
<style scoped>
.extra-options {
  gap: 16px;
  border-top: 1px solid var(--line);
  padding-top: 13px;
}
.extra-options label {
  flex-direction: row;
  align-items: center;
  gap: 8px;
}
.extra-options select {
  width: auto;
  padding-top: 7px;
  padding-bottom: 7px;
}
.trace-picker {
  grid-template-columns: minmax(0, 1fr) minmax(0, 1.5fr) auto;
}
.metrics {
  grid-template-columns: repeat(4, minmax(0, 1fr));
  font-size: 13px;
  color: var(--text);
}
.metrics b {
  color: var(--fg);
}
.metrics b.red,
.failed b,
.failed .time {
  color: var(--red);
}
.filter {
  width: auto;
  max-width: min(100%, 180px);
}
.waterfall {
  overflow: auto;
  max-height: 440px;
}
.span-row {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(0, 1fr) 80px;
  gap: 14px;
  width: 100%;
  padding: 10px;
  text-align: left;
  border-color: transparent;
  border-bottom: 1px solid var(--line);
  white-space: normal;
}
.label {
  min-width: 0;
  display: grid;
  gap: 4px;
}
.label b,
.label small {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.label svg {
  width: 14px;
  height: 14px;
  vertical-align: middle;
  margin-right: 4px;
}
.track {
  height: 10px;
  border-radius: 6px;
  position: relative;
  background: var(--line);
  overflow: hidden;
}
.track span {
  position: absolute;
  min-width: 2px;
  background: var(--blue);
  height: 100%;
  border-radius: 6px;
}
.failed .track span {
  background: var(--red);
}
.track .unknown {
  background: var(--muted);
}
.time {
  text-align: right;
  font-variant-numeric: tabular-nums;
}
.detail {
  padding: 14px;
  background: var(--soft);
  border-radius: 10px;
}
.detail button {
  min-height: 30px;
  margin-top: 8px;
}
@media (max-width: 690px) {
  .trace-picker {
    grid-template-columns: 100%;
  }
}
@container (max-width:540px) {
  .trace-heading > .grow {
    flex: 1 0 100%;
  }
  .trace-heading > button:not(.icon) {
    flex: 1 0 auto;
    padding: 0 8px;
    gap: 5px;
  }
  .trace-heading {
    gap: 7px;
  }
}
@container (max-width:490px) {
  .metrics {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
  .metrics > div:nth-child(3) {
    border: none;
    padding-left: 0;
  }
  .span-row {
    grid-template-columns: minmax(0, 1fr) 74px;
    gap: 8px;
  }
  .track {
    grid-row: 2;
    grid-column: 1/-1;
    height: 6px;
  }
}
</style>
