<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import {
  Plus,
  Server,
  SquareTerminal,
  Pencil,
  Trash2,
  Maximize,
  Minimize,
  Power,
  KeyRound,
  ShieldCheck,
  Plug,
} from '@lucide/vue'
import { Terminal } from '@xterm/xterm'
import { FitAddon } from '@xterm/addon-fit'
import '@xterm/xterm/css/xterm.css'
import { api } from '../api'
import { type Host, hostError } from '../ssh'
import SshHostEditor from './SshHostEditor.vue'
import Modal from './Modal.vue'

const emit = defineEmits<{ active: [value: boolean] }>()
const secure =
  location.protocol === 'https:' || ['localhost', '127.0.0.1', '[::1]'].includes(location.hostname)
const hosts = ref<Host[]>([]),
  selected = ref<Host>(),
  query = ref(''),
  error = ref('')
const groups = computed(() => [...new Set(hosts.value.map((h) => h.group))])
const filtered = computed(() =>
  groups.value
    .map((group) => ({
      group,
      items: hosts.value.filter(
        (h) =>
          h.group === group &&
          [h.name, h.host, h.username, h.group]
            .join(' ')
            .toLowerCase()
            .includes(query.value.toLowerCase()),
      ),
    }))
    .filter((g) => g.items.length),
)
const editor = ref<'add' | 'edit'>(),
  login = ref(false),
  method = ref<'password' | 'key'>('password')
const secret = ref(''),
  passphrase = ref(''),
  fileError = ref(''),
  reading = ref(false)
const state = ref<'idle' | 'connecting' | 'online'>('idle')
const active = computed(() => state.value !== 'idle')
const mount = ref<HTMLDivElement>(),
  wide = ref(false)
const keys = [
  ['Esc', '\x1b'],
  ['Tab', '\t'],
  ['Ctrl+C', '\x03'],
  ['↑', '\x1b[A'],
  ['↓', '\x1b[B'],
  ['←', '\x1b[D'],
  ['→', '\x1b[C'],
]
let socket: WebSocket | undefined,
  term: Terminal | undefined,
  observer: ResizeObserver | undefined,
  attempt = 0
let timer = 0
function clearSecret() {
  secret.value = ''
  passphrase.value = ''
  fileError.value = ''
}
watch(method, clearSecret)
function closeLogin() {
  login.value = false
  clearSecret()
}
async function readKey(e: Event) {
  const input = e.target as HTMLInputElement
  const file = input.files?.[0]
  if (!file) return
  reading.value = true
  secret.value = ''
  fileError.value = ''
  try {
    if (file.size > 32768) throw Error()
    const value = await file.text()
    if (!value.includes('PRIVATE KEY-----')) throw Error()
    if (login.value && method.value === 'key') secret.value = value
  } catch {
    fileError.value = '请选择 32 KiB 以内的文本私钥文件。'
  } finally {
    reading.value = false
    input.value = ''
  }
}
async function load(id?: string) {
  error.value = ''
  try {
    hosts.value = await api<Host[]>('ssh/hosts')
    selected.value = hosts.value.find((h) => h.id === id) ?? hosts.value[0]
  } catch (e) {
    error.value = hostError(e)
  }
}
function saved(h: Host) {
  editor.value = undefined
  query.value = ''
  void load(h.id)
}
async function remove(h: Host) {
  if (!confirm('从工作台移除「' + h.name + '」？服务器上的账号和文件不会改变。')) return
  try {
    await api('ssh/hosts/' + h.id + '?revision=' + h.revision, 'DELETE')
    await load()
  } catch (e) {
    error.value = hostError(e)
  }
}
function send(data: string) {
  if (state.value !== 'online' || socket?.readyState !== WebSocket.OPEN) return
  if (socket.bufferedAmount > 512 * 1024 || data.length > 65536) {
    error.value = '输入过长或网络拥堵，本次输入已取消。'
    return
  }
  for (const chunk of data.match(/[\s\S]{1,4096}/gu) ?? [])
    socket.send(JSON.stringify({ type: 'input', data: chunk }))
}
function setupTerminal() {
  const el = mount.value!
  const t = (term = new Terminal({
    cursorBlink: true,
    scrollback: 2500,
    fontSize: 14,
    lineHeight: 1.2,
    fontFamily: 'Menlo, Consolas, "Liberation Mono", monospace',
    theme: { background: '#0c1424', foreground: '#d9e6fa', cursor: '#79dfc4' },
  }))
  const fit = new FitAddon()
  t.loadAddon(fit)
  t.open(el)
  t.parser.registerOscHandler(52, () => true)
  t.onData(send)
  t.onResize(({ cols, rows }) => {
    if (state.value === 'online' && socket?.readyState === WebSocket.OPEN)
      socket.send(JSON.stringify({ type: 'resize', cols, rows }))
  })
  observer = new ResizeObserver(() => {
    if (term === t && el.clientWidth) fit.fit()
  })
  observer.observe(el)
  fit.fit()
}
const reasons: Record<string, string> = {
  fingerprint: '主机指纹发生变化，已阻止登录。请联系管理员核实后再编辑主机。',
  connect: '连接失败，请核对网络、用户名、密码或私钥口令，以及服务器允许的认证方式。',
  limit: '工作台已有 4 个终端连接，请先断开其他会话。',
  invalid: '连接票据或输入无效，请刷新页面重新连接。',
  idle: '连接超时或长时间没有输入，已断开。',
  expired: '登录已过期或主机配置已更新，请刷新页面。',
  closed: '远程会话已结束。',
}
function disconnect() {
  attempt++
  window.clearTimeout(timer)
  socket?.close()
  socket = undefined
  observer?.disconnect()
  term?.dispose()
  term = undefined
  state.value = 'idle'
  wide.value = false
  emit('active', false)
  closeLogin()
}
async function connect() {
  const h = selected.value
  if (!h || !secure || active.value || reading.value) return
  const run = ++attempt
  state.value = 'connecting'
  emit('active', true)
  error.value = ''
  login.value = false
  try {
    const { ticket } = await api<{ ticket: string }>(
      'ssh/hosts/' + h.id + '/ticket?revision=' + h.revision,
      'POST',
    )
    if (run !== attempt) return
    await nextTick()
    if (run !== attempt) return
    setupTerminal()
    const url = new URL('/api/ssh/terminal', location.href)
    url.protocol = location.protocol === 'https:' ? 'wss:' : 'ws:'
    const ws = (socket = new WebSocket(url))
    ws.binaryType = 'arraybuffer'
    timer = window.setTimeout(() => {
      if (run === attempt) {
        disconnect()
        error.value = '连接超时，请检查反向代理和 SSH 服务。'
      }
    }, 28000)
    ws.onopen = () => {
      if (run !== attempt) return
      ws.send(
        JSON.stringify({
          type: 'open',
          ticket,
          method: method.value,
          secret: secret.value,
          passphrase: passphrase.value,
          cols: term!.cols,
          rows: term!.rows,
        }),
      )
      clearSecret()
    }
    ws.onmessage = ({ data }) => {
      if (run !== attempt) return
      if (data === 'ready') {
        window.clearTimeout(timer)
        state.value = 'online'
        ws.send(JSON.stringify({ type: 'resize', cols: term!.cols, rows: term!.rows }))
        void nextTick(() => {
          if (run === attempt) term?.focus()
        })
      } else if (data instanceof ArrayBuffer) term!.write(new Uint8Array(data))
    }
    ws.onclose = (e) => {
      if (run !== attempt) return
      disconnect()
      error.value = reasons[e.reason] || '终端连接中断，请核对登录状态和反向代理的 WebSocket 配置。'
    }
  } catch (e) {
    if (run === attempt) {
      disconnect()
      error.value = hostError(e)
    }
  }
}
function warn(e: BeforeUnloadEvent) {
  if (active.value) {
    e.preventDefault()
    e.returnValue = true
  }
}
onMounted(() => {
  void load()
  window.addEventListener('beforeunload', warn)
  window.addEventListener('pagehide', disconnect)
})
onBeforeUnmount(() => {
  disconnect()
  window.removeEventListener('beforeunload', warn)
  window.removeEventListener('pagehide', disconnect)
})
</script>
<template>
  <section class="ssh">
    <div class="panel hosts">
      <header>
        <h2>
          <Server />主机列表 <small>{{ hosts.length }}</small>
        </h2>
        <button class="primary" :disabled="active" @click="editor = 'add'"><Plus />添加主机</button>
      </header>
      <input
        v-if="hosts.length"
        v-model.trim="query"
        placeholder="搜索名称、分组、地址"
        aria-label="搜索 SSH 主机"
      />
      <div class="scroll">
        <p v-if="!filtered.length">
          {{ hosts.length ? '没有匹配的主机' : '添加内网服务器后，可从这里登录。' }}
        </p>
        <div v-for="g in filtered" :key="g.group" class="group">
          <small>{{ g.group || '未分组' }}</small>
          <button
            v-for="h in g.items"
            :key="h.id"
            class="host"
            :class="{ selected: h.id === selected?.id }"
            :disabled="active"
            @click="
              () => {
                selected = h
                error = ''
              }
            "
          >
            <Server /><span
              ><b>{{ h.name }}</b
              ><small>{{ h.username }}@{{ h.host }} · {{ h.port }}</small></span
            >
          </button>
        </div>
      </div>
    </div>
    <div class="console" :class="{ wide }">
      <header>
        <div class="identity">
          <SquareTerminal /><b>{{ selected?.name || 'SSH 终端' }}</b>
        </div>
        <div class="row" v-if="selected">
          <template v-if="active">
            <button
              class="icon"
              :aria-label="wide ? '还原终端' : '放大终端'"
              @click="
                () => {
                  wide = !wide
                  term?.focus()
                }
              "
            >
              <Minimize v-if="wide" /><Maximize v-else />
            </button>
            <button @click="disconnect"><Power />断开</button>
          </template>
          <template v-else>
            <button class="icon" aria-label="编辑主机" @click="editor = 'edit'"><Pencil /></button>
            <button class="icon" aria-label="删除主机" @click="remove(selected)"><Trash2 /></button>
          </template>
        </div>
      </header>
      <div class="screen" @keydown.stop @click="term?.focus()">
        <div v-if="active" class="terminal" ref="mount"></div>
        <div v-if="state !== 'online'" class="intro">
          <div class="glyph"><SquareTerminal /></div>
          <template v-if="state === 'connecting'"
            ><h2>正在连接 {{ selected?.host }}</h2>
            <span>核验服务器身份并建立会话…</span></template
          >
          <template v-else-if="selected">
            <h2>{{ selected.username }}@{{ selected.host }}</h2>
            <span>端口 {{ selected.port }} · {{ selected.group || '未分组' }}</span>
            <button v-if="secure" class="primary" @click="login = true"><Plug />连接主机</button>
          </template>
          <template v-else
            ><h2>连接第一台主机</h2>
            <span>在浏览器里使用密码或私钥登录内网服务器</span>
            <button class="primary" @click="editor = 'add'"><Plus />添加 SSH 主机</button></template
          >
          <p class="notice" v-if="!secure">
            远程登录需要 HTTPS。请通过 HTTPS 访问工作台，并为反向代理开启 WebSocket。
          </p>
        </div>
      </div>
      <div v-if="state === 'online'" class="keys">
        <button
          v-for="[name, data] in keys"
          :key="name"
          @mousedown.prevent
          @click="
            () => {
              send(data)
              term?.focus()
            }
          "
        >
          {{ name }}
        </button>
        <button
          @click="
            () => {
              term?.clear()
              term?.focus()
            }
          "
        >
          清屏
        </button>
      </div>
      <div class="status">
        <span :class="{ online: state === 'online' }">{{
          state === 'online' ? '已连接' : active ? '连接中' : '未连接'
        }}</span>
        <small v-if="active && selected"
          >{{ selected.username }}@{{ selected.host }} · {{ selected.port }}</small
        >
        <small v-else>密码和私钥仅用于当次连接</small>
      </div>
    </div>
  </section>
  <p v-if="error" role="alert" class="message">{{ error }}</p>
  <SshHostEditor
    v-if="editor"
    :entry="editor === 'edit' ? selected : undefined"
    :groups="groups.filter(Boolean)"
    @close="editor = undefined"
    @saved="saved"
  />
  <Modal v-if="login && selected" title="登录 SSH 主机" @close="closeLogin">
    <form autocomplete="off" class="stack" @submit.prevent="connect">
      <div class="summary">
        <b
          ><ShieldCheck />{{ selected.name }} · {{ selected.username }}@{{ selected.host }} ·
          {{ selected.port }}</b
        ><code>{{ selected.fingerprint }}</code>
      </div>
      <label
        >认证方式<select aria-label="认证方式" v-model="method">
          <option value="password">密码</option>
          <option value="key">私钥</option>
        </select></label
      >
      <label v-if="method === 'password'"
        >SSH 密码<input
          required
          type="password"
          autocomplete="new-password"
          maxlength="1024"
          v-model="secret"
      /></label>
      <template v-else>
        <label>选择私钥文件<input type="file" :disabled="reading" @change="readKey" /></label>
        <label
          >SSH 私钥<textarea
            required
            rows="3"
            :disabled="reading"
            autocomplete="off"
            spellcheck="false"
            maxlength="32768"
            placeholder="选择文件或粘贴私钥，最多 32 KiB"
            v-model="secret"
          ></textarea>
        </label>
        <label
          >私钥口令<input
            type="password"
            autocomplete="new-password"
            maxlength="1024"
            v-model="passphrase"
            placeholder="未加密时留空"
        /></label>
        <p v-if="fileError" class="red">{{ fileError }}</p>
      </template>
      <p>凭据会经工作台服务器用于本次登录，不写入数据库。离开终端或 15 分钟无输入将断开连接。</p>
      <footer>
        <button type="button" @click="closeLogin">取消</button
        ><button class="primary" :disabled="!secret || reading"><KeyRound />登录并连接</button>
      </footer>
    </form></Modal
  >
</template>
<style scoped>
.ssh {
  display: grid;
  grid-template-columns: 300px minmax(0, 1fr);
  gap: 16px;
  min-height: 515px;
  height: calc(100dvh - 165px);
}
.hosts {
  gap: 14px;
  min-height: 0;
  padding: 16px;
}
.hosts h2 {
  font-size: 16px;
}
.scroll {
  overflow: auto;
  min-height: 0;
  scrollbar-width: thin;
}
.hosts p,
form p {
  font-size: 13px;
  line-height: 1.6;
  color: var(--muted);
}
.group {
  display: grid;
  gap: 5px;
  margin: 4px 0 16px;
}
.group > small {
  padding: 0 6px;
  overflow-wrap: anywhere;
}
button.host {
  justify-content: flex-start;
  text-align: left;
  padding: 10px;
  min-width: 0;
}
.host span,
.host b,
.host small,
.identity b {
  display: block;
  min-width: 0;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.host small {
  margin-top: 5px;
}
.console {
  background: #0c1424;
  color: #e3eeff;
  border: 1px solid #24344d;
  border-radius: 14px;
  min-width: 0;
  overflow: hidden;
  display: flex;
  flex-direction: column;
}
.console.wide {
  position: fixed;
  inset: 0;
  z-index: 90;
  border-radius: 0;
}
.console header,
.status {
  background: #142138;
  padding: 10px 16px;
  gap: 10px;
}
.console header {
  border-bottom: 1px solid #253753;
  min-height: 56px;
}
.identity,
.summary b,
.status,
.keys {
  display: flex;
  align-items: center;
  gap: 9px;
  min-width: 0;
}
.identity svg {
  color: #8db9ff;
}
.console button:not(.primary) {
  color: #c0cfe7;
  border-color: #33445d;
  background: transparent;
  min-height: 32px;
}
.console button:not(.primary):hover {
  background: #283954;
}
.screen {
  flex: 1;
  min-height: 0;
  position: relative;
}
.terminal,
.intro {
  position: absolute;
  inset: 12px;
}
.terminal :deep(.xterm-helper-textarea) {
  padding: 0;
  border: 0;
  background: transparent;
}
.intro {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  text-align: center;
  gap: 12px;
  color: #a6b8d4;
  overflow-wrap: anywhere;
}
.intro h2 {
  max-width: 100%;
  font-size: 19px;
  color: #e3eeff;
}
.intro button {
  margin-top: 10px;
}
.glyph {
  background: #1a2c4b;
  color: #86b2ff;
  border-radius: 17px;
  padding: 14px;
  margin-bottom: 8px;
}
.glyph svg {
  width: 34px;
  height: 34px;
  display: block;
}
.keys {
  overflow-x: auto;
  padding: 7px 12px;
  gap: 5px;
  scrollbar-width: thin;
}
.keys button {
  font-size: 12px;
  padding: 0 9px;
  white-space: nowrap;
}
.status {
  font-size: 12px;
  color: #b8c8df;
  justify-content: space-between;
}
.status small {
  color: inherit;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.status span {
  white-space: nowrap;
}
.status span:before {
  content: '';
  display: inline-block;
  width: 7px;
  height: 7px;
  background: #7d90ae;
  border-radius: 50%;
  margin-right: 7px;
}
.status span.online:before {
  background: #59dfb9;
}
.summary {
  border-radius: 10px;
  background: var(--soft);
  padding: 13px;
  overflow-wrap: anywhere;
}
.summary code {
  display: block;
  margin-top: 8px;
  color: var(--muted);
  font-size: 12px;
}
.notice {
  max-width: 390px;
  color: #ffcf8d;
  line-height: 1.7;
}
.message {
  margin: 12px 0;
  padding: 12px;
  background: var(--paper);
  border: 1px solid var(--line);
  border-radius: 10px;
  overflow-wrap: anywhere;
}
@media (max-width: 1000px) {
  .ssh {
    grid-template-columns: 245px minmax(0, 1fr);
  }
  .hosts {
    padding: 11px;
  }
  .hosts header {
    flex-wrap: wrap;
  }
}
@media (max-width: 760px) {
  .ssh {
    display: flex;
    flex-direction: column;
    height: auto;
  }
  .scroll {
    max-height: 152px;
  }
  .console {
    height: max(420px, 62dvh);
  }
  .console.wide {
    height: auto;
  }
  .console header,
  .status {
    padding: 9px;
  }
  .hosts {
    gap: 9px;
  }
  .intro h2 {
    font-size: 16px;
  }
  .hosts:has(button:disabled) .scroll {
    display: none;
  }
}
</style>
