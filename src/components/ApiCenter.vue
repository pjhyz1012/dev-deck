<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import {
  Send,
  Star,
  Clock,
  Trash2,
  Copy,
  Terminal,
  ArrowDownToLine,
  GitCompareArrows,
  RefreshCw,
  Braces,
  Sparkles,
  Server,
  Plus,
  ArrowRight,
  Variable,
} from '@lucide/vue'
import Modal from './Modal.vue'
import { api, ApiError } from '../api'
import { uid, type Workspace } from '../model'
import type { Development } from '../development'
import { jsonFormat } from '../transforms'
import { differences } from '../diff'
import {
  methods,
  render,
  blankRequest,
  importCurl,
  curlFor,
  hasCredentials,
  validFavorite,
  type debugSession,
  type Target,
  type Draft,
  type ResponseData,
} from '../request'
const props = defineProps<{
  dev: Development
  workspace: Workspace
  session: ReturnType<typeof debugSession>
}>()
const emit = defineEmits<{ environments: []; analyze: [text: string]; message: [text: string] }>()
const endpoint = 'projects/' + props.dev.selected + '/debug'
const targets = ref<Target[]>([])
const d = computed(() => props.session.request)
const selected = computed(() => targets.value.find((t) => t.id === d.value.targetId))
const peers = computed(() =>
  targets.value.filter((t) => t.name === selected.value?.name && t.stage !== selected.value?.stage),
)
const peer = ref('')
const tab = ref<'query' | 'headers' | 'body' | 'variables'>('query')
const fields = { query: '请求参数', headers: '请求头', body: '请求体', variables: '环境变量' }
const hints = {
  query: '每行一个参数，自动编码，允许同名参数\npage=1\nsize=10',
  headers: '每行一个请求头\nContent-Type: application/json\nAuthorization: Bearer {{token}}',
  body: '输入 JSON 或文本。非 JSON 请指定 Content-Type。',
  variables: '每行一个变量，仅本环境生效\norderId=1001\ntoken=临时令牌',
}
const library = ref<'favorites' | 'history'>('favorites')
const favorites = computed(() =>
  (props.workspace.requests || []).filter((f) => f.project === props.dev.selected),
)
const dialog = ref<'' | 'save' | 'import' | 'export' | 'confirm'>('')
const text = ref('')
const error = ref('')
const loading = ref(false)
const busy = ref(false)
const names = computed(() => [...new Set(targets.value.map((t) => t.name))])
const varsKey = (t: Target) => t.id + ':' + t.revision
const editor = computed({
  get() {
    return tab.value === 'variables'
      ? props.session.variables[varsKey(selected.value!)] || ''
      : d.value[tab.value]
  },
  set(value: string) {
    if (tab.value === 'variables') props.session.variables[varsKey(selected.value!)] = value
    else d.value[tab.value] = value
  },
})
type Job = { target: Target; request: ReturnType<typeof render> }
type Outcome = { target: Target; response?: ResponseData; error?: string }
const pending = ref<Job[]>([])
const outcomes = ref<Outcome[]>([])
const raw = ref(false)
const showHeaders = ref(false)
const diff = computed(() => {
  const [a, b] = outcomes.value.map((r) => r.response)
  if (!a || !b) return ''
  const status = a.status === b.status ? '' : 'HTTP ' + a.status + ' → ' + b.status + '\n'
  return status + differences(a.body, b.body)
})
function format(body: string) {
  if (raw.value || body.length > 150000) return body
  try {
    return jsonFormat(body, false)
  } catch {
    return body
  }
}
watch(
  () => d.value.targetId,
  () => {
    peer.value = ''
    outcomes.value = []
  },
)
watch(
  () => d.value.method,
  (m) => {
    if (m === 'GET' && tab.value === 'body') tab.value = 'query'
  },
)
function message(e: unknown) {
  return (e as Error).message
}
async function load() {
  if (!props.dev.selected) return
  peer.value = ''
  outcomes.value = []
  loading.value = true
  error.value = ''
  try {
    targets.value = await api<Target[]>(endpoint)
    if (!selected.value && targets.value.length)
      props.session.request = blankRequest(
        targets.value.find((t) => t.stage !== 'PROD')?.id || targets.value[0].id,
      )
  } catch (e) {
    error.value = message(e)
  } finally {
    loading.value = false
  }
}
onMounted(load)
function choose(name: string) {
  const options = targets.value.filter((t) => t.name === name)
  const t = options.find((t) => t.stage === selected.value?.stage) || options[0]
  props.session.request = blankRequest(t.id)
  tab.value = 'query'
  error.value = ''
}
function switchTarget(event: Event) {
  const select = event.target as HTMLSelectElement
  if (hasCredentials(d.value)) {
    select.value = d.value.targetId
    error.value = '当前请求含明文凭据，请移除或改用环境变量再切换。'
    return
  }
  d.value.targetId = select.value
  error.value = ''
}
function restore(req: Draft) {
  if (!targets.value.some((t) => t.id === req.targetId)) {
    error.value = '原服务已移除或不再授权'
    return
  }
  props.session.request = { ...req }
  tab.value = req.method !== 'GET' && req.body ? 'body' : 'query'
  outcomes.value = []
  peer.value = ''
  error.value = ''
}
function open(mode: 'save' | 'import' | 'export') {
  error.value = ''
  text.value = ''
  try {
    if (mode === 'export')
      text.value = curlFor(
        selected.value!.base,
        render(d.value, props.session.variables[varsKey(selected.value!)] || ''),
      )
    if (mode === 'save' && hasCredentials(d.value))
      throw Error('请先将凭据改为 {{token}} 等环境变量，再收藏模板')
    dialog.value = mode
  } catch (e) {
    error.value = message(e)
  }
}
function close() {
  dialog.value = ''
  text.value = ''
  pending.value = []
  error.value = ''
}
function save() {
  const item = {
    id: uid(),
    project: props.dev.selected,
    name: text.value.trim(),
    request: { ...d.value },
  }
  if (item.request.method === 'GET') item.request.body = ''
  if (!validFavorite(item)) {
    error.value = '请输入收藏名称，模板总长度不得超过 2 万字符'
    return
  }
  props.workspace.requests ??= []
  const list = props.workspace.requests
  const index = list.findIndex((f) => f.project === item.project && f.name === item.name)
  if (index >= 0) {
    error.value = '名称已使用，请换一个名称'
    return
  }
  if (list.length >= 50) {
    error.value = '收藏已达 50 条，请先移除不需要的模板'
    return
  }
  list.unshift(item)
  library.value = 'favorites'
  close()
}
function importCommand() {
  try {
    restore(importCurl(text.value, targets.value))
    close()
    emit('message', '已导入，尚未发送')
  } catch (e) {
    error.value = message(e)
  }
}
function remove(id: string) {
  if (confirm('从收藏中移除此请求模板？'))
    props.workspace.requests = props.workspace.requests?.filter((f) => f.id !== id)
}
function prepare(compare: boolean) {
  if (busy.value || !selected.value) return
  error.value = ''
  try {
    const target = selected.value
    if (d.value.method !== 'GET' && !target.writable)
      throw Error('当前环境仅允许 GET。如需写入，请在环境管理中编辑该环境的 API 调试权限。')
    const items = [target]
    if (compare) {
      const other = peers.value.find((t) => t.id === peer.value)
      if (!other || d.value.method !== 'GET') throw Error('请选择另一个环境并使用 GET')
      if (hasCredentials(d.value)) throw Error('请先把凭据替换为各环境的变量')
      items.push(other)
    }
    pending.value = items.map((t) => ({
      target: t,
      request: render(d.value, props.session.variables[varsKey(t)] || ''),
    }))
    if (compare || target.stage === 'PROD' || d.value.method !== 'GET') dialog.value = 'confirm'
    else execute(false)
  } catch (e) {
    error.value = message(e)
  }
}
const errors: Record<number, string> = {
  400: '请检查路径、请求头或请求体格式',
  403: '操作未授权或会话已失效',
  422: '请核对工作台服务器上的内网地址解析和该环境的 API 调试授权',
  404: '环境已移除或调试权限已关闭，请刷新',
  409: '服务配置已变更，请刷新后重试',
  413: '请求体超过 256 KiB 或响应超过 1 MiB',
  502: '目标连接失败，请检查地址或服务状态',
  504: '请求超时，请先核对远端状态再决定是否重试',
}
async function execute(confirmed: boolean) {
  if (busy.value || !pending.value.length) return
  const jobs = pending.value
  const draft = { ...d.value }
  if (draft.method === 'GET') draft.body = ''
  close()
  busy.value = true
  outcomes.value = []
  showHeaders.value = raw.value = false
  try {
    outcomes.value = await Promise.all(
      jobs.map(async ({ target, request }): Promise<Outcome> => {
        try {
          const response = await api<ResponseData>(endpoint + '/' + target.id, 'POST', {
            ...request,
            revision: target.revision,
            confirmed,
          })
          return { target, response }
        } catch (e) {
          return { target, error: (e instanceof ApiError && errors[e.status]) || message(e) }
        }
      }),
    )
    for (const r of outcomes.value) {
      props.session.history.unshift({
        draft: { ...draft, targetId: r.target.id },
        stage: r.target.stage,
        status: r.response?.status || 0,
        time: Date.now(),
      })
      props.session.history.splice(30)
    }
  } finally {
    busy.value = false
  }
}
async function copy(value: string) {
  try {
    await navigator.clipboard.writeText(value)
    if (dialog.value) close()
    emit('message', '已复制')
  } catch {
    error.value = '浏览器不允许复制，请选中文本手动复制'
  }
}
function beautify() {
  error.value = ''
  try {
    d.value.body = jsonFormat(d.value.body, false)
  } catch {
    error.value = '请求体不是有效 JSON'
  }
}
</script>
<template>
  <section class="stack lab">
    <header class="wrap">
      <h2><Terminal />API 调试</h2>
      <select
        v-if="dev.list.length"
        aria-label="调试项目"
        :value="dev.selected"
        :disabled="busy"
        @change="dev.choose(($event.target as HTMLSelectElement).value)"
      >
        <option v-for="p in dev.list" :key="p.id" :value="p.id">{{ p.name }}</option>
      </select>
      <i />
      <button
        class="icon"
        v-if="dev.project"
        aria-label="刷新调试服务"
        :disabled="loading || busy"
        @click="load"
      >
        <RefreshCw />
      </button>
      <button v-if="selected" :disabled="busy" @click="open('import')"><Terminal />导入 cURL</button>
      <button v-if="selected" :disabled="busy" @click="restore(blankRequest(d.targetId))">
        <Plus />新请求
      </button>
    </header>
    <p v-if="error && !dialog" class="red" role="alert">{{ error }}</p>
    <p v-if="loading || dev.loading">正在加载服务…</p>
    <p v-else-if="dev.failure" role="alert">{{ dev.failure }}</p>
    <article v-else-if="!selected" class="panel onboard">
      <span class="tile"><Server /></span>
      <h2>连接调试环境</h2>
      <p>在环境管理中添加或编辑服务环境，将 API 调试设为只读或允许读写。</p>
      <button @click="$emit('environments')">打开环境管理<ArrowRight /></button>
    </article>
    <div v-else class="layout">
      <div class="stack work">
        <article class="panel composer">
          <div class="row wrap targets">
            <select
              aria-label="调试服务"
              :value="selected.name"
              :disabled="busy"
              @change="choose(($event.target as HTMLSelectElement).value)"
            >
              <option v-for="name in names" :key="name">{{ name }}</option>
            </select>
            <select
              aria-label="调试环境"
              :value="d.targetId"
              @change="switchTarget"
              :disabled="busy"
              :class="{ red: selected.stage === 'PROD' }"
            >
              <option
                v-for="t in targets.filter((t) => t.name === selected?.name)"
                :key="t.id"
                :value="t.id"
              >
                {{ t.stage }}
              </option>
            </select>
            <code class="base">{{ selected.base }}</code>
            <button class="plain" :disabled="busy" @click="open('save')"><Star />收藏请求</button>
          </div>
          <div class="row urlbar">
            <select aria-label="请求方法" v-model="d.method" :disabled="busy">
              <option v-for="m in methods" :key="m">{{ m }}</option>
            </select>
            <input
              aria-label="请求路径"
              class="grow"
              maxlength="4096"
              v-model="d.path"
              :disabled="busy"
              placeholder="/api/orders/{{orderId}}"
            />
            <button class="primary" :disabled="busy" @click="prepare(false)">
              <Send />{{ busy ? '请求中' : '发送' }}
            </button>
          </div>
          <div class="row wrap">
            <div class="switches">
              <button
                v-for="(label, key) in fields"
                :key="key"
                :class="{ selected: tab === key }"
                :disabled="key === 'body' && d.method === 'GET'"
                @click="tab = key"
              >
                {{ label }}
              </button>
            </div>
            <i />
            <button v-if="tab === 'body'" class="plain" :disabled="busy" @click="beautify">
              <Braces />格式化
            </button>
            <button class="plain" :disabled="busy" @click="open('export')">
              <ArrowDownToLine />导出 cURL
            </button>
          </div>
          <textarea
            class="input"
            :aria-label="fields[tab]"
            v-model="editor"
            :placeholder="hints[tab]"
            :disabled="busy"
            spellcheck="false"
            rows="6"
            maxlength="262144"
          />
          <small v-if="tab === 'variables'"
            ><Variable />变量仅在当前服务和环境生效，刷新后清空。使用双花括号引用。</small
          >
          <small v-else
            >路径、参数、请求头和正文支持变量，例如 <code v-pre>{{ orderId }}</code>。{{
              selected.writable ? '写操作需确认。' : '当前仅允许 GET。'
            }}</small
          >
          <div class="row wrap comparebar" v-if="peers.length && d.method === 'GET'">
            <GitCompareArrows /><b>{{ selected.stage }}</b
            ><ArrowRight />
            <select aria-label="对比环境" v-model="peer" :disabled="busy">
              <option value="">选择对比环境</option>
              <option v-for="p in peers" :key="p.id" :value="p.id">{{ p.stage }}</option>
            </select>
            <button :disabled="!peer || busy" @click="prepare(true)">对比响应</button>
          </div>
        </article>
        <article class="panel output">
          <header class="wrap">
            <h2>响应结果</h2>
            <i />
            <button class="plain" v-if="outcomes.length" @click="showHeaders = !showHeaders">
              {{ showHeaders ? '查看正文' : '响应头' }}
            </button>
            <button class="plain" v-if="outcomes.length && !showHeaders" @click="raw = !raw">
              {{ raw ? '格式化' : '查看原文' }}
            </button>
          </header>
          <div v-if="!outcomes.length" class="empty">
            {{ busy ? '等待服务响应…' : '发送请求后，在这里查看状态码、耗时和响应内容。' }}
          </div>
          <div v-if="diff" class="changes">
            <b>响应差异</b>
            <pre>{{ diff }}</pre>
          </div>
          <div class="results-grid" :class="{ double: outcomes.length > 1 }">
            <div v-for="r in outcomes" :key="r.target.id" class="response">
              <div class="row wrap">
                <b>{{ r.target.stage }}</b>
                <template v-if="r.response">
                  <span class="result" :class="r.response.status < 300 ? 'SUCCESS' : 'FAILURE'">{{
                    r.response.status
                  }}</span>
                  <small>{{ r.response.elapsed }} ms · {{ r.response.bytes }} B</small><i />
                  <button class="icon" aria-label="复制响应" @click="copy(r.response.body)">
                    <Copy />
                  </button>
                </template>
              </div>
              <p class="red" v-if="r.error" role="alert">{{ r.error }}</p>
              <template v-if="r.response">
                <pre>{{
                  showHeaders
                    ? JSON.stringify(r.response.headers, null, 2)
                    : format(r.response.body) || '（无正文）'
                }}</pre>
                <button
                  class="plain"
                  v-if="r.response.status >= 400"
                  @click="
                    $emit('analyze', 'HTTP ' + r.response.status + '\n' + r.response.body.slice(0, 5800))
                  "
                >
                  <Sparkles />交给 AI 分析
                </button>
              </template>
            </div>
          </div>
        </article>
      </div>
      <article class="panel library">
        <div class="switches">
          <button :class="{ selected: library === 'favorites' }" @click="library = 'favorites'">
            <Star />收藏
          </button>
          <button :class="{ selected: library === 'history' }" @click="library = 'history'">
            <Clock />历史
          </button>
        </div>
        <template v-if="library === 'favorites'">
          <p v-if="!favorites.length">收藏常用模板，下次直接载入。</p>
          <div v-for="item in favorites" :key="item.id" class="row book">
            <button class="plain grow" :disabled="busy" @click="restore(item.request)">
              <span
                >{{ item.name }}<small>{{ item.request.method }} · {{ item.request.path }}</small></span
              >
            </button>
            <button class="icon" :aria-label="'删除收藏 ' + item.name" @click="remove(item.id)">
              <Trash2 />
            </button>
          </div>
        </template>
        <template v-else>
          <small>最近 30 次，仅当前项目会话可见。</small>
          <button
            class="plain grow book"
            v-for="(h, index) in session.history"
            :key="index"
            :disabled="busy"
            @click="restore(h.draft)"
          >
            <span
              >{{ h.draft.method }} {{ h.draft.path
              }}<small
                >{{ h.stage }} · {{ h.status || '失败' }} ·
                {{ new Date(h.time).toLocaleTimeString() }}</small
              ></span
            >
          </button>
          <button v-if="session.history.length" @click="session.history.splice(0)">清空历史</button>
        </template>
      </article>
    </div>
    <Modal
      v-if="dialog"
      :title="
        dialog === 'save'
          ? '收藏请求'
          : dialog === 'confirm'
            ? '确认请求'
            : dialog === 'import'
              ? '导入 cURL'
              : '导出 cURL'
      "
      @close="close"
    >
      <template v-if="dialog === 'save'">
        <label
          >收藏名称<input autofocus maxlength="70" v-model="text" @keydown.enter.prevent="save"
        /></label>
        <p>以下模板会明文保存在工作台和备份中，不保存环境变量值。请检查业务数据和凭据。</p>
        <pre
          >{{ d.method }} {{ d.path
          }}{{ '\n' + d.query + '\n' + d.headers + (d.method === 'GET' ? '' : '\n' + d.body) }}</pre>
        <button class="primary" @click="save">保存收藏</button>
      </template>
      <template v-else-if="dialog === 'confirm'">
        <p>请核对目标地址。写操作可能改变远端数据，生产环境请求请谨慎。</p>
        <div v-for="job in pending" :key="job.target.id">
          <b :class="{ red: job.target.stage === 'PROD' }"
            >{{ job.target.stage }} · {{ job.request.method }}</b
          >
          <pre
            >{{ job.target.base + job.request.path
            }}{{ job.request.body ? '\n' + job.request.body : '' }}</pre>
        </div>
        <footer>
          <button @click="close">取消</button
          ><button class="primary" @click="execute(true)">确认发送</button>
        </footer>
      </template>
      <template v-else>
        <p>
          {{
            dialog === 'import'
              ? '仅解析常用参数，不执行命令。地址须匹配当前项目。'
              : '已替换环境变量，可能含有密钥，请勿分享。'
          }}
        </p>
        <textarea
          rows="10"
          aria-label="cURL 命令"
          v-model="text"
          :readonly="dialog === 'export'"
          spellcheck="false"
        />
        <button class="primary" v-if="dialog === 'import'" @click="importCommand">解析导入</button>
        <button class="primary" v-else @click="copy(text)">复制命令</button>
      </template>
      <p v-if="error" class="red" role="alert">{{ error }}</p>
    </Modal>
  </section>
</template>
<style scoped>
.lab {
  gap: 14px;
  min-width: 0;
}
.lab h2 svg {
  color: var(--blue);
}
.lab > header select {
  max-width: min(360px, 100%);
}
.lab button,
.lab select {
  font-size: 13px;
}
.layout {
  display: grid;
  grid-template-columns: minmax(0, 1fr) clamp(230px, 21%, 320px);
  gap: 16px;
  align-items: start;
}
.work,
.response {
  min-width: 0;
}
.composer,
.output,
.library {
  gap: 14px;
}
.lab .plain:not(.grow) {
  color: var(--blue);
  font-size: 13px;
}
.targets select {
  max-width: 100%;
}
.base {
  color: var(--muted);
  font-size: 12px;
  overflow-wrap: anywhere;
  flex: 1;
  min-width: 120px;
}
.urlbar input,
.urlbar select,
.urlbar button {
  min-height: 43px;
}
.urlbar select {
  font-weight: 700;
  color: var(--blue);
  background: var(--tint);
}
.urlbar input {
  font-family: monospace;
}
.urlbar button {
  padding: 0 22px;
}
textarea,
pre {
  font:
    13px/1.75 'SFMono-Regular',
    Consolas,
    monospace;
  tab-size: 2;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  width: 100%;
}
pre {
  margin: 8px 0;
  background: var(--soft);
  border: 1px solid var(--line);
  border-radius: 9px;
  padding: 12px;
  max-height: 420px;
  overflow: auto;
}
.composer .input {
  padding: 14px;
  min-height: 140px;
}
.composer small {
  margin-top: -7px;
}
.composer small svg {
  vertical-align: middle;
}
.comparebar {
  padding-top: 13px;
  border-top: 1px solid var(--line);
  font-size: 13px;
  color: var(--blue);
}
.comparebar select {
  color: var(--fg);
}
.library .switches {
  width: 100%;
  flex-wrap: nowrap;
}
.library .switches button {
  flex: 1;
  white-space: nowrap;
  padding: 0 8px;
}
.library {
  max-height: 78vh;
  overflow: auto;
}
.library > * {
  flex: none;
}
.library .book {
  padding: 9px 0;
  border-bottom: 1px solid var(--line);
}
.library span {
  text-align: left;
  overflow-wrap: anywhere;
}
.library small {
  font-size: 12px;
}
.results-grid {
  display: grid;
  gap: 12px;
  grid-template-columns: minmax(0, 1fr);
}
.double {
  grid-template-columns: repeat(2, minmax(0, 1fr));
}
.changes {
  font-size: 13px;
  color: var(--blue);
}
.changes pre {
  max-height: 200px;
  background: var(--tint);
  color: var(--fg);
}
.onboard {
  align-items: center;
  padding: 50px 20px;
  text-align: center;
}
.lab .empty {
  padding: 24px 4px;
}
@media (max-width: 1150px) {
  .layout {
    grid-template-columns: minmax(0, 1fr);
  }
  .library {
    max-height: 410px;
  }
}
@container (max-width:600px) {
  .double {
    grid-template-columns: minmax(0, 1fr);
  }
  .base {
    order: 5;
    flex-basis: 100%;
  }
  .urlbar {
    gap: 5px;
  }
  .urlbar select,
  .urlbar input,
  .urlbar button {
    padding: 0 7px;
    font-size: 12px;
  }
  .urlbar button svg {
    display: none;
  }
  .composer .switches {
    width: 100%;
  }
  .composer .switches button {
    padding: 0 4px;
    font-size: 12px;
    flex: 1;
    white-space: nowrap;
  }
  .comparebar {
    gap: 5px;
  }
  .comparebar select,
  .comparebar button {
    font-size: 12px;
    padding: 0 6px;
    min-height: 34px;
  }
}
</style>
