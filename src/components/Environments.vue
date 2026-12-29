<script setup lang="ts">
import { computed, onMounted, onBeforeUnmount, ref, watch } from 'vue'
import {
  Activity,
  Server,
  Plus,
  RefreshCw,
  ArrowUpRight,
  ArrowRight,
  Search,
  TriangleAlert,
  GitCompareArrows,
  Pencil,
  CheckCircle2,
  Layers,
  Clock,
} from '@lucide/vue'
import { api } from '../api'
import type { Development } from '../development'
import { checkUrl } from '../model'
import {
  abnormal,
  apiLevel,
  apiLabels,
  blank,
  compare,
  commit,
  healthLabels,
  matrix,
  stages,
  version,
  type Stage,
  type Entry,
} from '../environments'
import EnvironmentEditor from './EnvironmentEditor.vue'
import Modal from './Modal.vue'
const props = defineProps<{ dev: Development }>()
defineEmits<{ projects: [] }>()
const path = 'projects/' + props.dev.selected + '/environments'
const entries = ref<Entry[]>([])
const bases = ref<string[]>([])
const apiBases = ref<string[]>([])
const writeBases = ref<string[]>([])
const editor = ref<Entry>()
const selected = ref('')
const detail = computed(() => entries.value.find((e) => e.id === selected.value))
const loading = ref(false)
const running = ref(false)
const checking = ref(new Set<string>())
const error = ref('')
const notice = ref('')
const query = ref('')
const filter = ref('all')
const source = ref<Stage>('TEST')
const target = ref<Stage>('PROD')
const comparing = ref(false)
const auto = ref(false)
const rows = computed(() => matrix(entries.value))
const visibleStages = computed(() => (comparing.value ? [source.value, target.value] : stages))
const countAsIssue = (e: Entry) => abnormal(e) || (e.type !== 'MANUAL' && !canCheck(e))
const abnormalCount = computed(() => entries.value.filter(countAsIssue).length)
const lastCheck = computed(() => entries.value.reduce((last, e) => Math.max(last, e.checkedAt), 0))
const stats = computed(() => [
  { title: '服务总数', count: rows.value.length, icon: Layers, color: 'var(--blue)' },
  { title: '已登记环境', count: entries.value.length, icon: Server, color: '#9662e9' },
  {
    title: '检查正常',
    count: entries.value.filter((e) => e.health === 'UP' && canCheck(e)).length,
    icon: CheckCircle2,
    color: '#0aa383',
  },
  { title: '需关注', count: abnormalCount.value, icon: TriangleAlert, color: '#e17b30' },
])
function canCheck(e: Entry) {
  return e.type !== 'MANUAL' && (e.onlineCheck || bases.value.includes(e.base))
}
const targets = computed(() => entries.value.filter(canCheck))
function status(e: Entry) {
  if (checking.value.has(e.id)) return '检查中'
  if (e.type === 'MANUAL') return '手动登记'
  return canCheck(e) ? healthLabels[e.health] : '地址未授权'
}
const visible = computed(() =>
  rows.value
    .map((row) => ({ ...row, diff: compare(row.items[source.value], row.items[target.value]) }))
    .filter((row) => {
      if (!row.name.toLowerCase().includes(query.value.trim().toLowerCase())) return false
      if (filter.value === 'diff') return row.diff.endsWith('不同')
      if (filter.value === 'alert')
        return visibleStages.value.some((stage) => {
          const e = row.items[stage]
          return e && countAsIssue(e)
        })
      return true
    }),
)
function alertsOnly() {
  switchMode(false)
  filter.value = 'alert'
  query.value = ''
}
function switchMode(value: boolean) {
  comparing.value = value
  filter.value = 'all'
}
function view(name: string, stage: Stage, entry?: Entry) {
  if (entry) selected.value = entry.id
  else editor.value = blank(name, stage)
}
function edit(e: Entry) {
  selected.value = ''
  editor.value = e
}
function time(ms: number) {
  return new Date(ms).toLocaleString('zh-CN', { hour12: false })
}
function links(e: Entry) {
  return [
    ['服务入口', e.base],
    ['Swagger', e.docs],
    ['配置中心', e.config],
    ['日志平台', e.logs],
  ].filter(([, url]) => checkUrl(url))
}
let disposed = false
let timer: number | undefined
async function load() {
  if (!props.dev.selected || loading.value || running.value) return
  editor.value = undefined
  loading.value = true
  error.value = notice.value = ''
  try {
    const data = await api<{
      entries: Entry[]
      bases: string[]
      apiBases: string[]
      writeBases: string[]
    }>(path)
    entries.value = data.entries
    bases.value = data.bases
    apiBases.value = data.apiBases || []
    writeBases.value = data.writeBases || []
  } catch (e) {
    error.value = (e as Error).message
  } finally {
    loading.value = false
  }
}
async function check(items: Entry[]) {
  if (running.value || loading.value || !items.length) return
  running.value = true
  error.value = notice.value = ''
  const queue = items.slice()
  const recovered: string[] = []
  let failed = 0
  async function worker() {
    while (queue.length && !disposed) {
      const e = queue.shift()!
      checking.value.add(e.id)
      try {
        const result = await api<Entry>(path + '/' + e.id + '/check?revision=' + e.revision, 'POST')
        const i = entries.value.findIndex((item) => item.id === e.id)
        if (i >= 0) entries.value[i] = result
        if (abnormal(e) && result.health === 'UP') recovered.push(e.name + ' ' + e.stage)
      } catch (ex) {
        failed++
        error.value = failed + ' 项检查请求失败，保留原记录。' + (ex as Error).message
      } finally {
        checking.value.delete(e.id)
      }
    }
  }
  try {
    await Promise.all(Array.from({ length: Math.min(4, items.length) }, worker))
  } finally {
    running.value = false
    notice.value = recovered.length ? '已恢复 · ' + recovered.join('、') : ''
  }
}
function schedule() {
  window.clearInterval(timer)
  if (auto.value)
    timer = window.setInterval(() => {
      if (!document.hidden && !editor.value && !running.value && !loading.value) check(targets.value)
    }, 60000)
}
watch(auto, schedule)
onMounted(load)
onBeforeUnmount(() => {
  disposed = true
  window.clearInterval(timer)
})
</script>
<template>
  <section class="stack env">
    <article class="panel">
      <header class="wrap">
        <h2><Server />项目环境</h2>
        <select
          class="project"
          aria-label="环境所属项目"
          v-if="dev.list.length"
          :value="dev.selected"
          @change="dev.choose(($event.target as HTMLSelectElement).value)"
        >
          <option v-for="p in dev.list" :key="p.id" :value="p.id">{{ p.name }}</option>
        </select>
        <i />
        <button
          v-if="dev.project"
          class="icon"
          aria-label="刷新环境列表"
          title="刷新环境列表"
          :disabled="running || loading"
          @click="load"
        >
          <RefreshCw />
        </button>
        <button
          class="primary"
          v-if="dev.project"
          :disabled="running || loading"
          @click="editor = blank()"
        >
          <Plus />添加服务
        </button>
      </header>
      <p v-if="dev.failure" class="red">
        {{ dev.failure }} <button @click="dev.init()">重新加载</button>
      </p>
      <p v-else-if="dev.loading || loading">正在加载环境…</p>
      <p v-else-if="!dev.project">
        请在开发中心创建项目后添加服务。 <button @click="$emit('projects')">前往开发中心</button>
      </p>
      <div v-else-if="entries.length" class="stats-grid">
        <div v-for="s in stats" :key="s.title" class="row stat">
          <span class="tile" :style="{ '--tone': s.color }"><component :is="s.icon" /></span>
          <div>
            <small>{{ s.title }}</small><strong>{{ s.count }}</strong>
          </div>
        </div>
      </div>
    </article>
    <p v-if="error" role="alert" class="red">{{ error }}</p>
    <div v-if="notice" role="status" class="info">{{ notice }}</div>
    <article v-if="dev.project && !loading && !entries.length && !error" class="panel welcome">
      <span class="tile"><Layers /></span>
      <h2>添加第一个服务</h2>
      <p>按服务名称关联开发、测试、验收和生产环境，查看健康状态与版本差异。</p>
      <button @click="editor = blank()"><Plus />登记服务环境</button>
      <small v-if="!bases.length">可直接填写内网地址，测试健康检查并配置该环境的 API 权限。</small>
    </article>
    <article v-if="entries.length" class="panel inventory">
      <header class="wrap">
        <div class="switches">
          <button :class="{ selected: !comparing }" @click="switchMode(false)">
            <Activity />健康概览</button
          ><button :class="{ selected: comparing }" @click="switchMode(true)">
            <GitCompareArrows />版本对比
          </button>
        </div>
        <i />
        <label class="check"
          ><input type="checkbox" :disabled="!targets.length" v-model="auto" />每分钟检查</label
        >
        <button :disabled="!targets.length || running || loading" @click="check(targets)">
          <RefreshCw :class="{ spin: running }" />{{ running ? '检查中' : '检查全部' }}
        </button>
      </header>
      <div v-if="abnormalCount" role="status" class="attention row wrap">
        <TriangleAlert />有 {{ abnormalCount }} 个环境需关注<i /><button
          class="plain"
          @click="alertsOnly"
        >
          查看异常
        </button>
      </div>
      <div class="row wrap filters">
        <label class="search-service row"
          ><Search /><input
            type="search"
            aria-label="搜索服务"
            v-model="query"
            placeholder="搜索服务名称"
        /></label>
        <select aria-label="筛选服务" v-model="filter">
          <option value="all">全部服务</option>
          <option value="alert">仅看异常</option>
          <option v-if="comparing" value="diff">仅看差异</option>
        </select>
        <i />
        <div v-if="comparing" class="pair row">
          <select aria-label="基准环境" v-model="source">
            <option v-for="s in stages" :key="s" :disabled="s === target">{{ s }}</option>
          </select>
          <ArrowRight />
          <select aria-label="对照环境" v-model="target">
            <option v-for="s in stages" :key="s" :disabled="s === source">{{ s }}</option>
          </select>
        </div>
      </div>
      <div class="matrix" :class="{ compare: comparing }">
        <div class="line heading">
          <span>服务名称</span
          ><span v-for="s in visibleStages" :key="s" :class="{ production: s === 'PROD' }">{{ s }}</span
          ><span v-if="comparing">对比结果</span>
        </div>
        <div class="line" v-for="row in visible" :key="row.name">
          <b class="service-name">{{ row.name }}</b>
          <button
            v-for="s in visibleStages"
            :key="s"
            class="cell"
            :class="{ missing: !row.items[s] }"
            :aria-label="row.name + ' ' + s"
            :disabled="!row.items[s] && running"
            @click="view(row.name, s, row.items[s])"
          >
            <span class="mobile-stage">{{ s }}</span>
            <template v-if="row.items[s]">
              <span v-if="!comparing" class="row wrap state">
                <span
                  class="result"
                  :class="canCheck(row.items[s]!) ? row.items[s]!.health : 'UNCHECKED'"
                  >{{ status(row.items[s]!) }}</span
                >
                <small v-if="row.items[s]!.checkedAt">{{ row.items[s]!.elapsed }} ms</small>
              </span>
              <span class="ver"
                >{{ version(row.items[s]!) || '版本未知'
                }}<small v-if="!row.items[s]!.detectedVersion && row.items[s]!.version"
                  >手填</small
                ></span
              >
              <small v-if="comparing" class="hash" :title="commit(row.items[s]!)"
                >{{ commit(row.items[s]!).slice(0, 12) || '提交未知'
                }}{{ !row.items[s]!.detectedCommit && row.items[s]!.commit ? ' · 手填' : '' }}</small
              >
            </template>
            <span v-else class="row"><Plus />添加</span>
          </button>
          <span class="diff" v-if="comparing" :class="{ different: row.diff.endsWith('不同') }">{{
            row.diff
          }}</span>
        </div>
      </div>
      <p class="empty" v-if="!visible.length">没有符合条件的服务</p>
      <small
        >{{
          lastCheck ? '最近检查 ' + time(lastCheck) + '。' : ''
        }}点击环境查看详情。状态为最近一次检查结果。{{
          targets.length
            ? '自动检查只在本页可见时运行。'
            : '编辑服务环境，选择 Spring Boot 或通用检查并保存即可启用。'
        }}</small
      >
    </article>
    <EnvironmentEditor
      v-if="editor"
      :entry="editor"
      :names="rows.map((r) => r.name)"
      :bases="bases"
      :api-bases="apiBases"
      :write-bases="writeBases"
      :path="path"
      @close="editor = undefined"
      @saved="load"
    />
    <Modal v-if="detail" :title="detail.name + ' · ' + detail.stage" @close="selected = ''">
      <div class="row wrap">
        <span class="result" :class="canCheck(detail) ? detail.health : 'UNCHECKED'">{{
          status(detail)
        }}</span>
        <small v-if="detail.checkedAt">{{ detail.elapsed }} ms · {{ detail.detail }}</small>
      </div>
      <div class="facts">
        <small>最近检查</small><span>{{ detail.checkedAt ? time(detail.checkedAt) : '暂无记录' }}</span>
        <small>检查方式</small
        ><span>{{
          detail.type === 'ACTUATOR'
            ? 'Spring Boot Actuator'
            : detail.type === 'HEALTH'
              ? '/health'
              : '手动登记'
        }}</span>
        <small>API 调试</small
        ><span
          >{{ apiLabels[apiLevel(detail.base, detail.apiAccess, apiBases, writeBases)]
          }}{{ detail.apiAccess === 'INHERIT' ? ' · 跟随部署' : '' }}</span
        >
        <small>部署版本</small
        ><span
          >{{ version(detail) || '未知' }}
          {{ detail.detectedVersion ? '· 检测' : detail.version ? '· 手填' : '' }}</span
        >
        <small>Git 提交</small
        ><code
          >{{ commit(detail) || '未知' }}
          {{ detail.detectedCommit ? '· 检测' : detail.commit ? '· 手填' : '' }}</code
        >
        <small v-if="detail.base">服务地址</small><span v-if="detail.base">{{ detail.base }}</span>
      </div>
      <div class="row wrap" v-if="links(detail).length">
        <a
          v-for="[label, url] in links(detail)"
          :key="label"
          :href="url"
          target="_blank"
          rel="noopener noreferrer"
          >{{ label }}<ArrowUpRight
        /></a>
      </div>
      <p v-if="error" class="red">{{ error }}</p>
      <footer>
        <button @click="edit(detail)" :disabled="running"><Pencil />编辑配置</button>
        <button v-if="canCheck(detail)" class="primary" :disabled="running" @click="check([detail])">
          <Clock />立即检查
        </button>
      </footer>
    </Modal>
  </section>
</template>
<style scoped>
.env {
  gap: 16px;
}
.env .project {
  flex: 1 1 210px;
  max-width: 370px;
}
.stats-grid {
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  gap: 10px;
  padding-top: 15px;
  border-top: 1px solid var(--line);
}
.stat {
  gap: 14px;
  padding: 2px 8px;
}
.stat strong {
  font-size: 24px;
  line-height: 1.3;
  font-variant-numeric: tabular-nums;
}
.stat + .stat {
  border-left: 1px solid var(--line);
  padding-left: 25px;
}
.stat .tile {
  width: 40px;
  height: 40px;
}
.inventory {
  gap: 14px;
}
.inventory .check {
  font-size: 13px;
}
.filters select,
.filters input {
  font-size: 13px;
}
.filters .search-service {
  flex-direction: row;
  position: relative;
  gap: 0;
}
.search-service svg {
  position: absolute;
  left: 11px;
  color: var(--muted);
  width: 16px;
}
.search-service input[type='search'] {
  width: 220px;
  padding-left: 34px;
}
.pair svg {
  color: var(--muted);
}
.env .welcome {
  align-items: center;
  text-align: center;
  padding: 55px 16px;
}
.env .welcome .tile {
  width: 54px;
  height: 54px;
}
.info,
.attention {
  padding: 9px 14px;
  background: var(--tint);
  border-radius: 9px;
  color: var(--blue);
  font-size: 13px;
  overflow-wrap: anywhere;
}
.attention {
  background: color-mix(in srgb, #e58e34 10%, var(--paper));
  color: color-mix(in srgb, #e07b24 78%, var(--fg));
}
.matrix {
  --columns: minmax(110px, 1.05fr) repeat(4, minmax(0, 1fr));
}
.compare {
  --columns: 1.05fr 1.1fr 1.1fr 1fr;
}
.line {
  display: grid;
  grid-template-columns: var(--columns);
  align-items: stretch;
  gap: 10px;
  padding: 12px 10px;
  overflow-wrap: anywhere;
}
.line + .line {
  border-bottom: 1px solid var(--line);
}
.line.heading {
  background: var(--soft);
  border-radius: 8px;
  font-size: 12px;
  color: var(--muted);
  font-weight: 600;
  letter-spacing: 0.5px;
}
.heading span {
  padding-left: 12px;
}
.production {
  color: var(--red);
}
.service-name,
.diff {
  display: flex;
  align-items: center;
  padding: 0 12px;
  min-width: 0;
}
.diff {
  font-size: 13px;
  color: var(--muted);
}
.different {
  color: var(--red);
  font-weight: 600;
}
.cell {
  flex-direction: column;
  align-items: start;
  gap: 6px;
  text-align: left;
  min-width: 0;
  padding: 12px 10px;
  background: var(--soft);
  border-color: transparent;
}
.cell:hover {
  border-color: var(--blue);
}
.cell.missing {
  color: var(--muted);
  background: transparent;
  align-items: center;
  border: 1px dashed var(--line);
  font-size: 12px;
}
.cell.missing svg {
  width: 14px;
}
.cell .state {
  gap: 7px;
}
.cell .state small {
  font-size: 11px;
  font-weight: 400;
}
.cell .ver {
  font-size: 13px;
  font-weight: 600;
}
.ver small {
  display: inline-block;
  margin-left: 6px;
  font-size: 11px;
  font-weight: 400;
}
.hash {
  font-family: monospace;
}
.mobile-stage {
  display: none;
}
.result.UP {
  --status: #0ba585;
}
.result.ERROR,
.result.DOWN {
  --status: #e45262;
}
.result.TIMEOUT,
.result.UNKNOWN {
  --status: #e69332;
}
.facts {
  display: grid;
  grid-template-columns: max-content minmax(0, 1fr);
  gap: 15px 20px;
  overflow-wrap: anywhere;
  line-height: 1.6;
  padding: 15px;
  background: var(--soft);
  border-radius: 10px;
}
.env a {
  display: inline-flex;
  gap: 4px;
  align-items: center;
  font-size: 13px;
  color: var(--blue);
  background: var(--tint);
  padding: 7px 10px;
  border-radius: 7px;
  text-decoration: none;
}
.env a svg {
  width: 14px;
}
.env a:hover {
  text-decoration: underline;
}
.spin {
  animation: rotate 1.5s linear infinite;
}
@keyframes rotate {
  to {
    transform: rotate(360deg);
  }
}
@container (max-width:840px) {
  .line {
    gap: 6px;
    padding: 10px 0;
  }
  .cell {
    padding: 10px 6px;
  }
  .stat + .stat {
    padding-left: 15px;
  }
}
@container (max-width:700px) {
  .stats-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
    row-gap: 14px;
  }
  .stat:nth-child(odd) {
    border: 0;
    padding-left: 0;
  }
  .stat strong {
    font-size: 21px;
  }
  .line {
    grid-template-columns: repeat(2, minmax(0, 1fr));
    gap: 8px;
    padding: 15px 0;
  }
  .heading {
    display: none;
  }
  .service-name,
  .diff {
    grid-column: 1/-1;
    padding: 0;
    margin: 3px 0;
  }
  .mobile-stage {
    display: block;
    font-size: 11px;
    letter-spacing: 0.5px;
    color: var(--muted);
  }
  .cell {
    padding: 10px;
    gap: 7px;
  }
  .cell.missing {
    align-items: start;
    justify-content: flex-start;
    gap: 13px;
  }
  .filters .search-service {
    flex: 1;
    min-width: 120px;
  }
  .filters .search-service input[type='search'] {
    width: 100%;
  }
  .filters i {
    display: none;
  }
  .env .project {
    flex-basis: 100%;
    max-width: 100%;
    order: 5;
  }
  .inventory .switches {
    width: 100%;
  }
  .switches button {
    flex: 1;
    padding: 0 6px;
    gap: 5px;
    white-space: nowrap;
  }
}
@media (max-width: 380px) {
  .env header {
    gap: 5px;
  }
  .env button {
    font-size: 12px;
  }
  .stat {
    gap: 6px;
  }
  .stat .tile {
    width: 29px;
    height: 29px;
  }
  .cell {
    padding: 8px;
  }
  .cell .state {
    gap: 3px;
  }
  .inventory header i {
    display: none;
  }
}
</style>
