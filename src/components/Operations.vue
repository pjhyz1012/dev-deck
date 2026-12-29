<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import {
  Database,
  GitCompareArrows,
  Layers,
  Radio,
  FileCode2,
  Play,
  Download,
  ChartNoAxesCombined,
  Bookmark,
  Search,
  ServerCog,
} from '@lucide/vue'
import { api, ApiError, serverMode } from '../api'
import type { Workspace } from '../model'
import type { Development } from '../development'
import {
  csv,
  download,
  explain,
  diffTables,
  labels,
  type Source,
  type CacheValue,
  type Result,
  type Definition,
} from '../operations'
import ScriptLibrary from './ScriptLibrary.vue'
import CodePane from './CodePane.vue'
import SourceSettings from './SourceSettings.vue'
import Reachability from './Reachability.vue'
const props = defineProps<{ dev: Development; workspace: Workspace; dark: boolean }>()
defineEmits<{ message: [text: string]; setup: [] }>()
const modes = {
  mysql: { name: 'MySQL 查询', icon: Database },
  schema: { name: '表结构对比', icon: GitCompareArrows },
  redis: { name: 'Redis 查询', icon: Layers },
  check: { name: '连通性', icon: Radio },
  scripts: { name: '脚本库', icon: FileCode2 },
  settings: { name: '数据源管理', icon: ServerCog },
}
const mode = ref<keyof typeof modes>(serverMode ? 'mysql' : 'scripts')
const sources = ref<Source[]>([])
const mysql = computed(() => sources.value.filter((s) => s.kind === 'mysql'))
const redis = computed(() => sources.value.filter((s) => s.kind === 'redis'))
const source = ref('')
const cache = ref('')
const prefix = computed(() => redis.value.find((s) => s.id === cache.value)?.prefix || '')
const sql = ref('')
const seed = ref('')
const error = ref('')
const busy = ref('')
const result = ref<Result>()
const plan = ref(false)
const tips = computed(() => (plan.value && result.value ? explain(result.value) : []))
const target = ref('')
const table = ref('')
const other = ref('')
const differences = ref<ReturnType<typeof diffTables>>()
const onlyChanged = ref(true)
const shown = computed(
  () => differences.value?.filter((d) => !onlyChanged.value || d.change !== '相同') || [],
)
const key = ref('')
const member = ref('')
const entry = ref<CacheValue>()
const prompt = computed(
  () =>
    (
      ({
        string: '字节',
        hash: '个字段',
        set: '个成员',
        list: '项',
        zset: '个成员',
      }) as Record<string, string>
    )[entry.value?.type || ''] || '',
)
const configError = ref('')
watch(
  [mode, source, sql, cache, target, table, other, key, member],
  () => {
    result.value = entry.value = differences.value = undefined
    error.value = ''
  },
  { flush: 'sync' },
)
watch(cache, () => {
  key.value = prefix.value
  member.value = ''
})
async function run(label: string, action: () => Promise<void>) {
  if (busy.value) return
  busy.value = label
  error.value = ''
  try {
    await action()
  } catch (e) {
    const messages: Record<number, string> = {
      400:
        mode.value === 'mysql'
          ? '仅允许单条 SELECT，请检查函数、注释或特殊字符。'
          : mode.value === 'redis'
            ? '请核对键前缀及成员格式。'
            : '请检查表名。',
      404: '未找到数据源或表，请检查名称和访问权限。',
      412: '无法解密连接密码，请在数据源管理中重新填写密码并保存。',
      413: '返回内容过大，请缩小范围。',
      422: 'SQL、字段或表名无效，请为重名列指定不同别名。',
      502: '连接或读取失败，请检查服务、凭证、权限及查询内容。',
    }
    error.value = e instanceof ApiError ? messages[e.status] || e.message : (e as Error).message
  } finally {
    busy.value = ''
  }
}
let request = 0
async function init(id?: string) {
  const token = ++request
  if (!serverMode) return
  configError.value = ''
  try {
    const response = await api<Source[]>('ops/sources')
    if (token !== request) return
    sources.value = response
    source.value = mysql.value[0]?.id || ''
    target.value = mysql.value[1]?.id || source.value
    cache.value = redis.value[0]?.id || ''
    const saved = response.find((item) => item.id === id)
    if (saved) selectSource(saved)
    key.value = prefix.value
    member.value = ''
  } catch (e) {
    configError.value = (e as Error).message
  }
}
function selectSource(s: Source) {
  if (s.kind === 'mysql') source.value = s.id
  else cache.value = s.id
}
async function useSource(s: Source) {
  await init(s.id)
  if (!configError.value && sources.value.some((item) => item.id === s.id)) mode.value = s.kind
}
onMounted(() => init())
function execute(analyze = false) {
  if (!source.value || busy.value || !sql.value.trim() || sql.value.length > 12000) return
  const snapshot = sql.value
  result.value = undefined
  run(analyze ? '计划' : '查询', async () => {
    const data = await api<Result>('ops/mysql/query', 'POST', {
      source: source.value,
      sql: snapshot,
      explain: analyze,
    })
    if (sql.value === snapshot) {
      result.value = data
      plan.value = analyze
    }
  })
}
function compare() {
  differences.value = undefined
  run('比较', async () => {
    const read = (source: string, table: string) =>
      api<Definition[]>('ops/mysql/table', 'POST', { source, table })
    const [a, b] = await Promise.all([
      read(source.value, table.value),
      read(target.value, other.value || table.value),
    ])
    differences.value = diffTables(a, b)
  })
}
function lookup() {
  entry.value = undefined
  run('读取', async () => {
    entry.value = await api<CacheValue>('ops/redis', 'POST', {
      source: cache.value,
      key: key.value,
      member: member.value,
    })
  })
}
function saveSQL() {
  seed.value = sql.value
  mode.value = 'scripts'
}
function load(text: string) {
  if (sql.value && sql.value !== text && !confirm('替换编辑器中的 SQL？')) return
  sql.value = text
  mode.value = 'mysql'
}
</script>
<template>
  <section class="stack operations">
    <div class="row wrap switch">
      <template v-for="(item, k) in modes" :key="k">
        <button
          v-if="serverMode || k === 'scripts'"
          :style="k === 'settings' ? { marginLeft: 'auto' } : undefined"
          :disabled="!!busy"
          :class="{ selected: mode === k }"
          @click="mode = k"
        >
          <component :is="item.icon" />{{ item.name }}
        </button>
      </template>
    </div>
    <p
      v-if="configError && mode !== 'scripts' && mode !== 'check' && mode !== 'settings'"
      role="alert"
      class="red"
    >
      {{ configError }}<button @click="init()">重新加载</button>
    </p>
    <SourceSettings v-if="mode === 'settings'" @changed="init" @use="useSource" />
    <ScriptLibrary
      v-else-if="mode === 'scripts'"
      :seed="seed"
      :workspace="workspace"
      @consumed="seed = ''"
      @message="$emit('message', $event)"
      @load="load"
    />
    <Reachability v-else-if="mode === 'check'" :dev="props.dev" @setup="$emit('setup')" />
    <article v-else-if="mode === 'redis'" class="panel">
      <header class="wrap">
        <h2><Layers />按键读取</h2>
        <small>仅支持指定前缀内的完整键名</small>
      </header>
      <p v-if="!redis.length">
        尚未配置 Redis 只读连接。<button class="plain" @click="mode = 'settings'">前往数据源管理</button>
      </p>
      <template v-else>
        <label
          >Redis 数据源<select v-model="cache" :disabled="!!busy">
            <option v-for="s in redis" :key="s.id" :value="s.id">{{ s.label }}</option>
          </select></label
        >
        <div class="pair">
          <label
            >完整键名<input maxlength="512" v-model="key" :disabled="!!busy" :placeholder="prefix + '…'"
          /></label>
          <label
            >字段、成员或列表下标（可选）<input maxlength="512" :disabled="!!busy" v-model="member"
          /></label>
        </div>
        <div class="row wrap">
          <button class="primary" :disabled="!!busy || !key.startsWith(prefix) || !key" @click="lookup">
            <Search />读取键</button
          ><small>允许前缀 {{ prefix }}</small>
        </div>
        <template v-if="entry">
          <p v-if="entry.type === 'none'">键不存在或已过期。</p>
          <template v-else>
            <div class="row wrap">
              <em>{{ entry.type }}</em><b v-if="entry.size >= 0">{{ entry.size }} {{ prompt }}</b
              ><small>{{ entry.ttl === -1 ? '无过期时间' : '剩余 ' + entry.ttl + ' 秒' }}</small>
            </div>
            <pre v-if="entry.value !== null">{{ entry.value || '（空字符串）' }}</pre>
            <p v-else-if="!entry.limited">
              {{
                member ? '成员或下标不存在，或类型暂不支持。' : '填写成员、字段或下标后可查看对应值。'
              }}
            </p>
            <p v-if="entry.limited" class="red">值超出预览限制，仅显示部分内容或大小。</p>
          </template>
        </template>
      </template>
    </article>
    <template v-else-if="mode === 'mysql'">
      <article class="panel">
        <header class="wrap">
          <h2><Database />只读查询</h2>
          <button @click="saveSQL" :disabled="!sql.trim() || sql.length > 12000 || !!busy">
            <Bookmark />存入脚本库
          </button>
        </header>
        <p v-if="!mysql.length">
          尚未配置 MySQL 只读连接。<button class="plain" @click="mode = 'settings'">
            前往数据源管理
          </button>
        </p>
        <label v-else
          >MySQL 数据源<select aria-label="MySQL 数据源" :disabled="!!busy" v-model="source">
            <option v-for="s in mysql" :key="s.id" :value="s.id">{{ s.label }}</option>
          </select></label
        >
        <CodePane
          tool="sql"
          :mode="0"
          :text="sql"
          :dark="dark"
          :wrap="true"
          label="只读 SQL"
          hint="SELECT 1 AS ready"
          @update="sql = $event"
          @run="execute()"
        />
        <div class="row wrap">
          <button
            class="primary"
            :disabled="!!busy || !source || !sql.trim() || sql.length > 12000"
            @click="execute()"
          >
            <Play />运行查询
          </button>
          <button
            :disabled="!!busy || !source || !sql.trim() || sql.length > 12000"
            @click="execute(true)"
          >
            <ChartNoAxesCombined />执行计划
          </button>
          <i /><small :class="{ red: sql.length > 12000 }"
            >{{ sql.length }} / 12000 · Ctrl / ⌘ + Enter</small
          >
        </div>
        <small
          >仅支持单条 SELECT。最多返回 200 行，单元格最多 4096 字符。查询和结果仅保留在当前页面。</small
        >
      </article>
      <article class="panel" v-if="result">
        <header class="wrap">
          <h2>
            {{ plan ? '执行计划' : '查询结果' }}<em>{{ result.rows.length }} 行</em
            ><small>{{ result.elapsed }} ms</small>
          </h2>
          <div class="row wrap">
            <button @click="download(csv(result), 'devdeck-results.csv', 'text/csv')">
              <Download />导出 CSV</button
            ><button
              @click="
                download(
                  JSON.stringify(
                    { columns: result.columns, rows: result.rows, truncated: result.truncated },
                    null,
                    2,
                  ),
                  'devdeck-results.json',
                  'application/json',
                )
              "
            >
              导出 JSON
            </button>
          </div>
        </header>
        <p v-if="result.truncated" role="alert" class="red">
          数据已截断，导出仅包含当前结果。请缩小查询范围。
        </p>
        <div v-if="plan" class="tips">
          <b>计划解读</b>
          <p v-for="(tip, i) in tips" :key="i">{{ tip }}</p>
          <p v-if="!tips.length">未命中常见扫描或排序提示，请结合数据量核对估算值。</p>
        </div>
        <div class="scroll">
          <table>
            <thead>
              <tr>
                <th v-for="(col, i) in result.columns" :key="i">{{ col }}</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="(row, n) in result.rows" :key="n">
                <td v-for="(v, i) in row" :key="i">
                  <small v-if="v === null">NULL</small><template v-else>{{ v }}</template>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
      </article>
    </template>
    <article v-else class="panel">
      <header class="wrap">
        <h2><GitCompareArrows />表结构对比</h2>
        <small>以左侧为基准，比较字段和索引</small>
      </header>
      <p v-if="!mysql.length">
        尚未配置 MySQL 只读连接。<button class="plain" @click="mode = 'settings'">前往数据源管理</button>
      </p>
      <template v-else>
        <div class="pair">
          <div class="stack">
            <label
              >基准数据源<select v-model="source" :disabled="!!busy">
                <option v-for="s in mysql" :key="s.id" :value="s.id">{{ s.label }}</option>
              </select></label
            >
            <label>基准表<input v-model.trim="table" maxlength="64" :disabled="!!busy" /></label>
          </div>
          <div class="stack">
            <label
              >目标数据源<select v-model="target" :disabled="!!busy">
                <option v-for="s in mysql" :key="s.id" :value="s.id">{{ s.label }}</option>
              </select></label
            >
            <label
              >目标表<input
                v-model.trim="other"
                maxlength="64"
                placeholder="留空使用基准表名"
                :disabled="!!busy"
            /></label>
          </div>
        </div>
        <div class="row wrap">
          <button class="primary" :disabled="!!busy || !table" @click="compare">比较结构</button
          ><label class="check"><input type="checkbox" v-model="onlyChanged" />仅看差异</label>
        </div>
        <template v-if="differences">
          <p>
            {{ differences.length }} 项中有
            {{ differences.filter((d) => d.change !== '相同').length }} 项差异
          </p>
          <div class="scroll" v-if="shown.length">
            <table>
              <thead>
                <tr>
                  <th>字段或索引</th>
                  <th>状态</th>
                  <th>基准</th>
                  <th>目标</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="d in shown" :key="d.key">
                  <td>{{ d.key }}</td>
                  <td>{{ d.change }}</td>
                  <td v-for="(attrs, i) in [d.attrs, d.next]" :key="i">
                    <p v-if="!Object.keys(attrs).length">—</p>
                    <p v-for="k in d.fields.length ? d.fields : Object.keys(attrs)" :key="k">
                      {{ labels[k] || k }} · {{ attrs[k] === null ? 'NULL' : (attrs[k] ?? '—') }}
                    </p>
                  </td>
                </tr>
              </tbody>
            </table>
          </div>
        </template>
      </template>
    </article>
    <p v-if="busy" role="status">{{ busy }}中…</p>
    <p v-if="error" class="red" role="alert">{{ error }}</p>
  </section>
</template>
<style scoped>
.switch button {
  gap: 6px;
  font-size: 13px;
}
.operations :deep(.cm-editor) {
  height: clamp(180px, 26vh, 330px);
}
.operations :deep(.code-pane) {
  border: 1px solid var(--line);
  border-radius: 10px;
  overflow: hidden;
}
.pair {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 16px;
}
.pair .stack,
.pair label {
  min-width: 0;
}
.tips,
pre {
  padding: 14px;
  background: var(--soft);
  border-radius: 10px;
  overflow-wrap: anywhere;
  white-space: pre-wrap;
  margin: 0;
}
.scroll {
  overflow: auto;
  max-height: 55vh;
}
table {
  border-collapse: separate;
  border-spacing: 0;
  width: 100%;
  font-size: 13px;
}
td,
th {
  text-align: left;
  padding: 10px 14px;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  min-width: 90px;
  max-width: 370px;
  border-bottom: 1px solid var(--line);
}
th {
  position: sticky;
  top: 0;
  background: var(--soft);
}
td p {
  min-width: 130px;
}
@media (max-width: 650px) {
  .pair {
    grid-template-columns: minmax(0, 1fr);
  }
  .switch {
    gap: 5px;
  }
  .switch button {
    padding: 0 8px;
    font-size: 12px;
  }
}
</style>
