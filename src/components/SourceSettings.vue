<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import {
  Database,
  Layers,
  Pencil,
  Plus,
  PlugZap,
  RotateCcw,
  Trash2,
  Check,
  ServerCog,
} from '@lucide/vue'
import { api, ApiError } from '../api'
import type { Source } from '../operations'
import Modal from './Modal.vue'

type Detail = Source & {
  host: string
  port: number
  database: string
  user: string
  tls: string
  revision: string
  configured: boolean
}
type Draft = Omit<Detail, 'revision' | 'configured'> & { password: string }
const emit = defineEmits<{ changed: [id?: string]; use: [source: Source] }>()
const list = ref<Detail[]>([])
const draft = ref<Draft>()
const original = ref<Detail>()
const removing = ref<Detail>()
const error = ref('')
const message = ref('')
const loading = ref(false)
const busy = ref('')
const form = ref<HTMLFormElement>()
const rootBlocked = computed(
  () => draft.value?.kind === 'mysql' && draft.value.user.trim().toLowerCase() === 'root',
)
const rootMessage = 'MySQL 数据源不支持 root，请使用对目标库有 SELECT 权限的独立只读账号。'
const mysqlErrors: Record<string, string> = {
  MYSQL_ROOT: rootMessage,
  MYSQL_AUTH: 'MySQL 拒绝登录，请核对账号、密码和 DevDeck 服务器的来源 IP 授权。',
  MYSQL_GRANT: '账号无权访问目标库或执行所需操作，请核对库名和只读授权。',
  MYSQL_DATABASE: '目标数据库不存在，请核对数据库名。',
  MYSQL_CERTIFICATE: '证书校验失败，请核对证书域名、有效期及 DevDeck 的 CA 信任配置。',
  MYSQL_TLS: 'TLS 握手失败，请核对 MySQL 的 TLS 支持、证书和协议版本。',
  MYSQL_DNS: '服务器无法解析主机名，请检查域名和容器 DNS。',
  MYSQL_CONNECT: '无法建立连接，请核对 MySQL 监听地址、端口和服务器网络。',
  MYSQL_TIMEOUT: '连接或读取超时，请检查网络、防火墙和数据库负载。',
  MYSQL_CONNECTION: 'MySQL 连接未完成，请核对主机、端口、网络和 TLS 配置。',
}
const needsPassword = computed(() => {
  const a = original.value,
    b = draft.value
  return !a || !b || a.host !== b.host || a.port !== b.port || a.user !== b.user || a.tls !== b.tls
})
const env = (s: Detail) => s.revision === 'env'
function blank(kind: Source['kind']): Draft {
  return {
    id: '',
    kind,
    label: '',
    host: '',
    port: kind === 'mysql' ? 3306 : 6379,
    database: kind === 'mysql' ? '' : '0',
    user: '',
    password: '',
    tls: 'verify',
    prefix: '',
  }
}
function edit(item?: Detail) {
  original.value = item
  error.value = message.value = ''
  if (!item) draft.value = blank('mysql')
  else {
    const { id, kind, label, host, port, database, user, tls, prefix } = item
    draft.value = { id, kind, label, host, port, database, user, tls, prefix, password: '' }
  }
}
function close() {
  if (busy.value) return
  draft.value = original.value = removing.value = undefined
  error.value = message.value = ''
}
watch(
  draft,
  () => {
    error.value = message.value = ''
  },
  { deep: true },
)
async function refresh() {
  loading.value = true
  error.value = ''
  try {
    list.value = await api<Detail[]>('ops/settings')
  } catch (e) {
    error.value = (e as Error).message
  } finally {
    loading.value = false
  }
}
onMounted(refresh)
async function submit(test = false) {
  if (!draft.value || rootBlocked.value || busy.value || !form.value?.reportValidity()) return
  busy.value = test ? 'check' : 'save'
  error.value = message.value = ''
  const payload = { source: draft.value, revision: original.value?.revision }
  try {
    if (test) {
      await api('ops/settings/check', 'POST', payload)
      message.value = '连接成功，基本读取正常'
    } else {
      const { id } = await api<{ id: string }>('ops/settings', 'POST', payload)
      draft.value = original.value = undefined
      emit('changed', id)
      await refresh()
      message.value = '已保存，连接配置立即生效'
    }
  } catch (e) {
    const messages: Record<number, string> = {
      400: '请检查主机名、端口、库名、只读账号和密码。主机无需填写协议。',
      409: '配置已变化，请关闭窗口并刷新列表后重试。',
      413: '最多可配置 24 个数据源。',
      412: '无法解密原密码，请重新输入后保存。',
      424: '账号认证失败或未授权，请检查密码和数据库授权。',
      502: '连接失败，请检查地址、TLS 证书、账号及读取权限。',
    }
    error.value =
      e instanceof ApiError
        ? mysqlErrors[e.code] || messages[e.status] || e.message
        : (e as Error).message
  } finally {
    busy.value = ''
  }
}
function confirmRemoval(s: Detail) {
  removing.value = s
  error.value = message.value = ''
}
async function remove() {
  const s = removing.value
  if (!s || busy.value) return
  busy.value = 'remove'
  try {
    await api(
      'ops/settings/' + encodeURIComponent(s.id) + '?revision=' + encodeURIComponent(s.revision),
      'DELETE',
    )
    removing.value = undefined
    emit('changed')
    await refresh()
    message.value = s.configured ? '已恢复环境配置' : '已删除数据源'
  } catch (e) {
    error.value = (e as Error).message
  } finally {
    busy.value = ''
  }
}
</script>
<template>
  <article class="panel sources">
    <header class="wrap">
      <h2>
        <ServerCog />数据源管理 <em>{{ list.length }} / 24</em>
      </h2>
      <button class="primary" @click="edit()" :disabled="loading || list.length >= 24">
        <Plus />新增数据源
      </button>
    </header>
    <small
      >用于只读查询和表结构对比。请使用独立的只读账号，连接密码加密保存，不随工作台 JSON 导出。</small
    >
    <p v-if="loading">正在加载…</p>
    <template v-else-if="!draft && !removing">
      <p role="alert" class="red" v-if="error">{{ error }}</p>
      <p v-else-if="message" role="status" class="success">{{ message }}</p>
      <p v-else-if="!list.length" class="empty">还没有数据源，添加 MySQL 或 Redis 连接后即可使用。</p>
    </template>
    <div v-for="s in list" :key="s.id" class="row wrap connection">
      <div class="row grow detail">
        <span class="badge" :class="{ cache: s.kind === 'redis' }"
          ><Database v-if="s.kind === 'mysql'" /><Layers v-else
        /></span>
        <div class="grow">
          <div class="row wrap">
            <strong>{{ s.label }}</strong><em>{{
              env(s) ? '环境配置' : s.configured ? '在线覆盖' : '在线配置'
            }}</em>
          </div>
          <small
            >{{ s.kind === 'mysql' ? 'MySQL' : 'Redis' }} · {{ s.host }}:{{ s.port }} / {{ s.database }}
            {{ s.prefix ? ' · ' + s.prefix : '' }}</small
          >
        </div>
      </div>
      <div class="row wrap actions">
        <button @click="emit('use', s)">去查询</button>
        <button @click="edit(s)" :aria-label="'编辑 ' + s.label"><Pencil />编辑</button>
        <button
          class="icon"
          v-if="!env(s)"
          @click="confirmRemoval(s)"
          :aria-label="(s.configured ? '恢复 ' : '删除 ') + s.label"
          :title="s.configured ? '恢复环境配置' : '删除数据源'"
        >
          <RotateCcw v-if="s.configured" /><Trash2 v-else />
        </button>
      </div>
    </div>
    <button class="plain reload" @click="refresh" :disabled="loading"><RotateCcw />刷新列表</button>
  </article>
  <Modal v-if="draft" :title="original ? '编辑数据源' : '新增数据源'" @close="close">
    <form ref="form" class="stack editor" @submit.prevent="submit()">
      <div class="types">
        <button
          v-for="kind in ['mysql', 'redis'] as const"
          type="button"
          :key="kind"
          :class="{ selected: draft.kind === kind }"
          :disabled="!!busy || !!original"
          :aria-pressed="draft.kind === kind"
          @click="draft.kind !== kind && (draft = blank(kind))"
        >
          <Database v-if="kind === 'mysql'" /><Layers v-else />{{ kind === 'mysql' ? 'MySQL' : 'Redis' }}
        </button>
      </div>
      <small v-if="original && env(original)"
        >保存后优先使用在线配置。原环境配置保留，可随时恢复。</small
      >
      <label
        >连接名称<input
          required
          maxlength="60"
          v-model.trim="draft.label"
          placeholder="如 订单服务 · 测试"
          :disabled="!!busy"
      /></label>
      <div class="pair address-fields">
        <label
          >主机<input
            required
            maxlength="253"
            autocomplete="off"
            v-model.trim="draft.host"
            placeholder="域名或 IPv4 地址"
            :disabled="!!busy"
        /></label>
        <label
          >端口<input
            required
            type="number"
            min="1"
            max="65535"
            v-model.number="draft.port"
            :disabled="!!busy"
        /></label>
      </div>
      <div class="pair">
        <label
          >{{ draft.kind === 'mysql' ? '数据库名' : '库编号'
          }}<input
            required
            v-model.trim="draft.database"
            :maxlength="draft.kind === 'mysql' ? 64 : 4"
            :pattern="draft.kind === 'mysql' ? undefined : '[0-9]+'"
            :disabled="!!busy"
        /></label>
        <label v-if="draft.kind === 'redis'"
          >键前缀<input
            required
            maxlength="128"
            v-model.trim="draft.prefix"
            placeholder="orders:"
            :disabled="!!busy"
        /></label>
        <label
          >只读账号<input
            required
            maxlength="128"
            autocomplete="off"
            v-model.trim="draft.user"
            :aria-invalid="rootBlocked"
            :aria-describedby="rootBlocked ? 'mysql-account-error' : undefined"
            :disabled="!!busy"
        /></label>
        <small v-if="rootBlocked" id="mysql-account-error" class="red root-warning" role="alert">{{
          rootMessage
        }}</small>
        <label
          >连接密码<input
            type="password"
            maxlength="1024"
            :required="needsPassword"
            autocomplete="new-password"
            :placeholder="needsPassword ? '请输入连接密码' : '留空沿用原密码'"
            v-model="draft.password"
            :disabled="!!busy"
        /></label>
        <label
          >传输安全<select aria-label="传输安全" v-model="draft.tls" :disabled="!!busy">
            <option value="verify">TLS · 验证证书</option>
            <option v-if="draft.kind === 'mysql'" value="required">TLS · 仅加密</option>
            <option v-else value="off">关闭 TLS</option>
          </select></label
        >
      </div>
      <small v-if="draft.kind === 'mysql' && draft.tls === 'verify'"
        >需启用 TLS，证书须受信任且与主机名匹配。请使用证书上的域名。</small
      >
      <small v-if="draft.tls !== 'verify'" class="red"
        >{{
          draft.tls === 'off' ? '密码和数据将以明文传输。' : '无法验证服务端身份。'
        }}仅用于隔离测试环境。</small
      >
      <small v-if="original && needsPassword">连接地址、账号或安全模式已变更，请重新填写密码。</small>
      <p role="status" v-if="message" class="row success"><Check />{{ message }}</p>
      <p role="alert" v-if="error" class="red">{{ error }}</p>
      <footer class="wrap">
        <button type="button" :disabled="!!busy || rootBlocked" @click="submit(true)">
          <PlugZap />{{ busy === 'check' ? '测试中…' : '测试连接' }}
        </button>
        <button class="primary" :disabled="!!busy || rootBlocked">
          {{ busy === 'save' ? '保存中…' : '保存数据源' }}
        </button>
      </footer>
    </form>
  </Modal>
  <Modal v-if="removing" :title="removing.configured ? '恢复环境配置' : '删除数据源'" @close="close">
    <p>
      {{
        removing.configured
          ? '移除在线修改，恢复原环境配置'
          : '仅删除工作台内的连接配置，不会删除数据库中的数据'
      }}。确认操作「{{ removing.label }}」？
    </p>
    <p v-if="error" class="red" role="alert">{{ error }}</p>
    <footer>
      <button @click="close" :disabled="!!busy">取消</button
      ><button class="danger" @click="remove" :disabled="!!busy">
        {{ removing.configured ? '确认恢复' : '确认删除' }}
      </button>
    </footer>
  </Modal>
</template>
<style scoped>
.root-warning {
  grid-column: 1/-1;
}
.editor input[aria-invalid='true'] {
  border-color: var(--red);
}

.sources header,
footer {
  justify-content: space-between;
}
.connection {
  border-top: 1px solid var(--line);
  padding-top: 16px;
  gap: 14px;
}
.detail {
  flex-basis: min(100%, 260px);
  gap: 14px;
}
.detail small {
  display: block;
  margin-top: 5px;
}
.badge {
  display: grid;
  place-items: center;
  width: 42px;
  height: 42px;
  flex: none;
  border-radius: 12px;
  background: var(--tint);
  color: var(--blue);
}
.cache {
  color: #cb5748;
  background: #fef0ed;
}
.actions {
  margin-left: auto;
}
.reload {
  align-self: flex-start;
}
.types,
.pair {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px;
}
.address-fields {
  grid-template-columns: minmax(0, 1fr) 98px;
}
.editor label {
  min-width: 0;
}
.success {
  color: var(--blue);
}
@media (max-width: 440px) {
  .pair:not(.address-fields) {
    grid-template-columns: minmax(0, 1fr);
  }
  .actions button {
    padding-inline: 8px;
  }
  .actions {
    gap: 6px;
  }
}
</style>
