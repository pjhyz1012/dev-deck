<script setup lang="ts">
import { computed, nextTick, ref, watch } from 'vue'
import {
  Archive,
  ArrowLeft,
  ArrowUpRight,
  BookPlus,
  History,
  Link2,
  RefreshCw,
  Search,
  Trash2,
} from '@lucide/vue'
import { api, ApiError } from '../api'
import { shortDate } from '../development'
import Modal from './Modal.vue'

const props = defineProps<{ active: boolean; pending: boolean }>()
defineEmits<{ open: [origin: string, id: string] }>()
const names = { build: '构建诊断', review: '代码审查', trace: '链路诊断' }
type Origin = keyof typeof names
interface Notes {
  title: string
  cause: string
  solution: string
  verification: string
  revision?: string
  savedAt?: number
}
interface Item {
  origin: Origin
  id: string
  at: number | null
  headline: string | null
  detail: string | null
  attention: boolean
  tags: string[]
  notes: Notes | null
}
interface Results {
  items: Item[]
  page: number
  stats: Record<Origin | 'total' | 'attention' | 'cases', number>
}
interface Match {
  item: Item
  reasons: string[]
}
const key = (row: Item) => row.origin + '/' + row.id
const cases = ref(false),
  origin = ref(''),
  days = ref(0),
  keyword = ref(''),
  attention = ref(false)
const results = ref<Results>(),
  current = ref<Item>(),
  matches = ref<Match[]>([])
const stats = computed(() => results.value?.stats)
const center = ref<HTMLElement>()
const draft = ref<Notes>(),
  mobileDetail = ref(false)
const busy = ref(false),
  saving = ref(false),
  loadingMatches = ref(false)
const error = ref(''),
  saveError = ref(''),
  matchError = ref('')
let request = 0,
  related = 0
function message(e: unknown) {
  if (e instanceof ApiError) {
    if (e.status === 404) return '原报告已删除，请刷新列表。'
    if (e.status === 409) return '案例已在其他页面修改或删除，请保留草稿内容，刷新后核对。'
    if (e.status === 400) return '请检查填写内容和长度。'
  }
  return (e as Error).message
}
async function select(row?: Item, detail = false) {
  const seq = ++related
  current.value = row
  mobileDetail.value = detail && !!row
  matches.value = []
  matchError.value = ''
  loadingMatches.value = false
  if (!row || row.at === null || !row.tags.length) return
  loadingMatches.value = true
  try {
    const data = await api<Match[]>('center/' + key(row) + '/similar')
    if (seq === related) matches.value = data
  } catch (e) {
    if (seq === related) matchError.value = message(e)
  } finally {
    if (seq === related) loadingMatches.value = false
  }
}
async function choose(row: Item) {
  void select(row, true)
  await nextTick()
  if (center.value && center.value.clientWidth <= 720) window.scrollTo(0, 0)
}
async function back() {
  mobileDetail.value = false
  await nextTick()
  center.value?.querySelector<HTMLButtonElement>('.record.selected')?.focus()
}
async function load(page = 1, preserve = false) {
  const seq = ++request
  busy.value = true
  error.value = ''
  const previous = preserve && current.value ? key(current.value) : ''
  try {
    const data = await api<Results>('center/search', 'POST', {
      origin: origin.value,
      days: days.value,
      keyword: keyword.value.trim(),
      attention: attention.value,
      cases: cases.value,
      page,
    })
    if (seq !== request) return
    results.value = data
    const selected = data.items.find((i) => key(i) === previous)
    void select(selected || data.items[0], !!selected && mobileDetail.value)
  } catch (e) {
    if (seq === request) {
      error.value = message(e)
      results.value = undefined
      void select()
    }
  } finally {
    if (seq === request) busy.value = false
  }
}
function change(value: boolean) {
  cases.value = value
  attention.value = false
  void load()
}
function clear() {
  origin.value = keyword.value = ''
  days.value = 0
  attention.value = false
  void load()
}
watch(
  () => props.active,
  (active) => {
    if (active) void load(results.value?.page, true)
  },
  { immediate: true },
)
function edit(row: Item) {
  saveError.value = ''
  draft.value = row.notes
    ? { ...row.notes }
    : { title: (row.headline || '').slice(0, 120), cause: '', solution: '', verification: '' }
}
async function persist(remove = false) {
  const row = current.value
  if (!row || saving.value) return
  if (remove && !confirm('删除这个故障案例？原报告会保留。')) return
  saving.value = true
  saveError.value = ''
  try {
    const url = 'center/' + key(row) + '/case'
    if (remove) await api(url + '?revision=' + encodeURIComponent(row.notes!.revision!), 'DELETE')
    else await api(url, 'PUT', draft.value)
    draft.value = undefined
    await load(results.value?.page, true)
  } catch (e) {
    if (remove) error.value = message(e)
    else saveError.value = message(e)
  } finally {
    saving.value = false
  }
}
</script>
<template>
  <div v-if="active" ref="center" class="stack center">
    <section class="panel">
      <header class="wrap">
        <div class="tabs">
          <button :class="{ selected: !cases }" :aria-pressed="!cases" @click="change(false)">
            <History />诊断历史
          </button>
          <button :class="{ selected: cases }" :aria-pressed="cases" @click="change(true)">
            <Archive />故障案例库
          </button>
        </div>
        <button
          class="icon"
          aria-label="刷新诊断中心"
          title="刷新诊断中心"
          :disabled="busy"
          @click="load(results?.page, true)"
        >
          <RefreshCw />
        </button>
      </header>
      <div class="metrics" v-if="stats" aria-label="筛选结果统计">
        <div>
          <small>{{ cases ? '案例总数' : '报告总数' }}</small><b>{{ stats.total }}</b>
        </div>
        <div v-for="(label, k) in names" :key="k">
          <small>{{ label }}</small><b>{{ stats[k] }}</b>
        </div>
        <div>
          <small>需关注</small><b :class="{ red: stats.attention }">{{ stats.attention }}</b>
        </div>
        <div v-if="!cases">
          <small>已有案例</small><b>{{ stats.cases }}</b>
        </div>
      </div>
      <form class="row wrap filters" @submit.prevent="load()">
        <input
          type="search"
          v-model="keyword"
          aria-label="检索诊断记录"
          placeholder="任务、文件、Trace ID 或案例"
          maxlength="120"
          @search="!keyword && load()"
        />
        <select aria-label="诊断来源" v-model="origin" @change="load()">
          <option value="">全部来源</option>
          <option v-for="(label, k) in names" :key="k" :value="k">{{ label }}</option>
        </select>
        <select aria-label="诊断时间范围" v-model.number="days" @change="load()">
          <option :value="0">全部时间</option>
          <option v-for="n in [7, 30, 90]" :key="n" :value="n">近 {{ n }} 天</option>
        </select>
        <label class="check"
          ><input type="checkbox" v-model="attention" @change="load()" />仅需关注</label
        >
        <button class="primary" :disabled="busy"><Search />检索</button>
        <button type="button" @click="clear">重置</button>
      </form>
      <small>{{
        cases
          ? '按案例更新时间筛选。原报告删除后，案例仍可查阅和编辑。'
          : '按报告生成时间筛选。构建失败或不稳定、审查有发现、链路有异常节点或性能指标升高时标为需关注。'
      }}</small>
    </section>
    <div v-if="error" role="alert" class="panel red">{{ error }}</div>
    <div v-if="busy" class="panel" role="status">正在读取诊断记录…</div>
    <div v-else-if="results && !current" class="panel no-results">
      <b>{{ cases ? '暂无符合条件的案例' : '暂无符合条件的报告' }}</b>
      <span>{{
        cases
          ? '在诊断历史中选择一份报告，点击「记录案例」即可整理处理经验。'
          : '可调整筛选条件，或在上方页签完成一次诊断或代码审查。'
      }}</span>
    </div>
    <div v-else-if="results && current" class="layout" :class="{ focused: mobileDetail }">
      <section class="panel records">
        <header>
          <h2>{{ cases ? '故障案例' : '诊断记录' }}</h2>
          <small>共 {{ results.stats.total }} 条</small>
        </header>
        <div class="stack rows">
          <button
            v-for="row in results.items"
            :key="key(row)"
            class="record"
            :class="{ selected: key(row) === key(current) }"
            :aria-pressed="key(row) === key(current)"
            @click="choose(row)"
          >
            <span class="row wrap"
              ><small>{{ names[row.origin] }}</small
              ><i /><small>{{ shortDate(cases ? row.notes!.savedAt! : row.at!) }}</small></span
            >
            <b>{{ cases ? row.notes?.title : row.headline }}</b>
            <span class="row wrap"
              ><small class="grow">{{ row.detail || '原报告已删除' }}</small
              ><small v-if="row.notes && !cases" class="tag">已有案例</small
              ><small v-else-if="row.attention" class="red">需关注</small></span
            >
          </button>
        </div>
        <footer v-if="results.stats.total > 12">
          <button :disabled="results.page <= 1" @click="load(results.page - 1)">上一页</button>
          <small>{{ results.page }} / {{ Math.ceil(results.stats.total / 12) }}</small>
          <button :disabled="results.page * 12 >= results.stats.total" @click="load(results.page + 1)">
            下一页
          </button>
        </footer>
      </section>
      <div class="stack details" :key="key(current)">
        <section class="panel">
          <button class="back" @click="back"><ArrowLeft />返回列表</button>
          <header class="wrap">
            <small
              >{{ names[current.origin] }} ·
              {{ current.at === null ? '原报告已删除' : shortDate(current.at) }}</small
            >
            <button
              v-if="current.at !== null"
              :disabled="pending"
              @click="$emit('open', current.origin, current.id)"
            >
              打开原报告<ArrowUpRight />
            </button>
          </header>
          <div>
            <h2>{{ current.headline || current.notes?.title }}</h2>
            <p v-if="current.detail">{{ current.detail }}</p>
            <div class="row wrap">
              <small
                v-for="tag in current.tags.filter((t) => t !== current?.detail)"
                :key="tag"
                class="tag"
                >{{ tag }}</small
              >
            </div>
          </div>
          <hr />
          <header class="wrap">
            <h2><Archive />故障案例</h2>
            <div class="row wrap">
              <button
                v-if="current.notes"
                aria-label="删除案例"
                class="icon red"
                :disabled="saving"
                @click="persist(true)"
              >
                <Trash2 />
              </button>
              <button :class="{ primary: !current.notes }" :disabled="saving" @click="edit(current)">
                <BookPlus />{{ current.notes ? '编辑案例' : '记录案例' }}
              </button>
            </div>
          </header>
          <div v-if="current.notes" class="notes">
            <b>{{ current.notes.title }}</b><small>更新于 {{ shortDate(current.notes.savedAt!) }}</small>
            <strong>故障原因</strong>
            <p>{{ current.notes.cause }}</p>
            <strong>处理步骤</strong>
            <p>{{ current.notes.solution }}</p>
            <strong>验证结果</strong>
            <p>{{ current.notes.verification }}</p>
          </div>
          <small v-else>确认问题解决后，记录原因、处理步骤和验证结果，方便下次排查。</small>
        </section>
        <section v-if="current.at !== null" class="panel">
          <h2><Link2 />相似问题</h2>
          <small v-if="loadingMatches">正在匹配历史记录…</small>
          <small v-else-if="matchError" class="red">{{ matchError }}</small>
          <small v-else-if="!matches.length"
            >暂无共同线索。匹配到相同异常、审查规则或构建分类后，会优先显示已有案例。</small
          >
          <article v-for="{ item, reasons } in matches" :key="key(item)">
            <small>{{ names[item.origin] }} · {{ item.notes ? '故障案例' : '历史报告' }}</small>
            <b>{{ item.notes?.title || item.headline }}</b>
            <small>共同线索 · {{ reasons.join('、') }}</small>
            <details v-if="item.notes">
              <summary>查看处理经验</summary>
              <div class="notes">
                <strong>原因</strong>
                <p>{{ item.notes.cause }}</p>
                <strong>处理步骤</strong>
                <p>{{ item.notes.solution }}</p>
                <strong>验证结果</strong>
                <p>{{ item.notes.verification }}</p>
              </div>
            </details>
            <button
              v-if="item.at !== null"
              :disabled="pending"
              @click="$emit('open', item.origin, item.id)"
            >
              查看相关报告<ArrowUpRight />
            </button>
          </article>
        </section>
      </div>
    </div>
    <Modal
      v-if="draft"
      :title="draft.revision ? '编辑故障案例' : '记录故障案例'"
      @close="!saving && (draft = undefined)"
    >
      <form class="stack" @submit.prevent="persist()">
        <label>案例标题<input required maxlength="120" v-model="draft.title" /></label>
        <label>故障原因<textarea required maxlength="1500" rows="2" v-model="draft.cause" /></label>
        <label>处理步骤<textarea required maxlength="4000" rows="4" v-model="draft.solution" /></label>
        <label
          >验证结果<textarea required maxlength="1500" rows="2" v-model="draft.verification" />
        </label>
        <small>案例仅保存在工作台。请勿填写密钥、密码或原始日志。删除原报告时会保留案例。</small>
        <p v-if="saveError" class="red" role="alert">{{ saveError }}</p>
        <footer>
          <button type="button" :disabled="saving" @click="draft = undefined">取消</button>
          <button
            class="primary"
            :disabled="
              saving ||
              ![draft.title, draft.cause, draft.solution, draft.verification].every((v) => v.trim())
            "
          >
            保存案例
          </button>
        </footer>
      </form>
    </Modal>
  </div>
</template>
<style scoped>
.no-results {
  text-align: center;
  padding: 36px 18px;
  color: var(--muted);
}
.center {
  container: diagnostics / inline-size;
}
.tabs button {
  gap: 6px;
}
.metrics {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(95px, 1fr));
  gap: 8px;
}
.metrics div,
article {
  padding: 12px 14px;
  background: var(--soft);
  border-radius: 10px;
}
.metrics div:first-child {
  background: var(--tint);
  color: var(--blue);
}
.metrics b {
  font-size: 22px;
  display: block;
  margin-top: 4px;
}
.filters input[type='search'] {
  flex: 1 1 245px;
}
.filters select {
  min-width: 115px;
}
.layout {
  display: grid;
  grid-template-columns: minmax(280px, 0.85fr) minmax(0, 1.35fr);
  gap: var(--gap);
  align-items: start;
}
.rows {
  gap: 6px;
  max-height: 65vh;
  overflow-y: auto;
  scrollbar-width: thin;
}
.record,
article,
.notes {
  display: flex;
  flex-direction: column;
  gap: 8px;
  align-items: stretch;
}
.record {
  border-color: transparent;
  padding: 12px;
  text-align: left;
  white-space: normal;
  overflow-wrap: anywhere;
  flex-shrink: 0;
}
.record:hover,
.record.selected {
  border-color: var(--line);
}
.record.selected {
  box-shadow: inset 3px 0 var(--blue);
}
.tag {
  padding: 3px 7px;
  border-radius: 6px;
  background: var(--tint);
  color: var(--blue);
}
.notes strong {
  margin-top: 8px;
  color: var(--muted);
  font-size: 13px;
}
.notes p {
  white-space: pre-wrap;
  line-height: 1.7;
}
article button,
.back {
  align-self: flex-start;
}
summary {
  cursor: pointer;
  color: var(--blue);
}
.back {
  display: none;
}
@container diagnostics (max-width:720px) {
  .layout {
    display: block;
  }
  .center:has(.focused) > section,
  .focused .records,
  .layout:not(.focused) .details {
    display: none;
  }
  .back {
    display: flex;
  }
  .rows {
    max-height: none;
  }
  .metrics {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }
  .metrics div {
    padding: 10px;
  }
  .filters select {
    flex: 1;
  }
}
@container (max-width:390px) {
  .tabs button {
    padding: 0 6px;
    font-size: 13px;
  }
  .tabs svg {
    display: none;
  }
  .filters select {
    padding-left: 6px;
    min-width: 98px;
  }
  .metrics div {
    padding: 7px;
  }
  .metrics small {
    font-size: 12px;
  }
}
</style>
