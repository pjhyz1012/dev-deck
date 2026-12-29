<script setup lang="ts">
import { computed, onMounted, ref, watch, nextTick } from 'vue'
import {
  Workflow,
  Play,
  Folder,
  ChevronRight,
  RefreshCw,
  Settings2,
  ArrowLeft,
  ShieldCheck,
  History,
} from '@lucide/vue'
import { api } from '../api'
import type { Development } from '../development'
import { reason, type Overview, type Grant, type Job, type Run } from '../jenkins'
import JenkinsRuns from './JenkinsRuns.vue'
import JenkinsBuild from './JenkinsBuild.vue'
import Modal from './Modal.vue'
const emit = defineEmits<{ local: [id: string] }>()
const props = defineProps<{ dev: Development; target: string }>()
const info = ref<Overview>(),
  jobs = ref<Job[]>([]),
  listing = ref(false),
  busy = ref(false)
const runs = ref<InstanceType<typeof JenkinsRuns>>()
const tab = ref<'jobs' | 'allowed' | 'history'>('jobs')
const folder = ref(''),
  query = ref(''),
  error = ref(''),
  notice = ref(''),
  dialogError = ref(''),
  tested = ref(false)
const settings = computed(() => info.value?.settings)
const grantMap = computed(() => new Map(info.value?.grants.map((g) => [g.path, g])))
const editor = ref<{ url: string; username: string; token: string; revision: string }>()
const permitting = ref(''),
  confirmed = ref(false),
  building = ref<Grant>()
const visible = computed(() => {
  const list: Job[] =
    tab.value === 'allowed'
      ? (info.value?.grants || []).map((g) => ({ path: g.path, kind: 'JOB', color: '' }))
      : jobs.value
  return list.filter((j) => j.path.toLowerCase().includes(query.value.toLowerCase()))
})
const name = (s: string) => s.split('/').at(-1)
function linked(s: string) {
  return props.dev.list
    .filter((p) => p.jobPath === s)
    .map((p) => p.name)
    .join('、')
}
let ticket = 0
async function browse(f: string) {
  const rev = settings.value?.revision
  const run = ++ticket
  listing.value = true
  error.value = ''
  jobs.value = []
  query.value = ''
  folder.value = f
  try {
    const list = await api<Job[]>('jenkins/jobs?revision=' + rev + '&folder=' + encodeURIComponent(f))
    if (run === ticket)
      jobs.value = list.sort(
        (a, b) =>
          Number(b.kind === 'FOLDER') - Number(a.kind === 'FOLDER') || a.path.localeCompare(b.path),
      )
  } catch (e) {
    if (run === ticket) error.value = reason(e)
  } finally {
    if (run === ticket) listing.value = false
  }
}
async function init() {
  try {
    info.value = await api<Overview>('jenkins')
    if (!settings.value?.ready) return
    const path = props.target
    if (path && grantMap.value.has(path)) {
      tab.value = 'allowed'
      building.value = grantMap.value.get(path)
    }
    await browse(path.split('/').slice(0, -1).join('/'))
    if (path && !building.value) query.value = name(path) || ''
  } catch (e) {
    error.value = reason(e)
  }
}
function configure() {
  const s = settings.value!
  editor.value = { url: s.url, username: s.username, token: '', revision: s.revision }
  dialogError.value = ''
  tested.value = false
}
watch(
  editor,
  () => {
    tested.value = false
    dialogError.value = ''
  },
  { deep: true },
)
function close() {
  if (busy.value) return
  editor.value = undefined
  permitting.value = ''
  dialogError.value = ''
  confirmed.value = false
}
async function change(action: 'test' | 'save' | 'restore') {
  const edit = editor.value
  if (busy.value || !edit) return
  if (action === 'restore' && !confirm('恢复部署配置后，当前所有构建授权将移除。确认继续？')) return
  if (
    action === 'save' &&
    edit.token &&
    info.value?.grants.length &&
    !confirm('保存新连接后需要重新授权所有任务，确认继续？')
  )
    return
  busy.value = true
  tested.value = false
  dialogError.value = ''
  try {
    if (action === 'test') {
      await api('jenkins/settings/test', 'POST', edit, 35000)
      tested.value = true
      return
    }
    info.value =
      action === 'save'
        ? await api<Overview>('jenkins/settings', 'POST', edit, 40000)
        : await api<Overview>('jenkins/settings?revision=' + edit.revision, 'DELETE')
    editor.value = undefined
    tab.value = 'jobs'
    jobs.value = []
    error.value = ''
    notice.value = action === 'restore' ? '已恢复部署配置' : 'Jenkins 连接已保存'
    void props.dev.init(props.dev.selected)
    if (settings.value?.ready) void browse('')
  } catch (e) {
    dialogError.value = reason(e)
  } finally {
    busy.value = false
  }
}
function authorize(path: string) {
  confirmed.value = false
  dialogError.value = ''
  permitting.value = path
}
async function allow() {
  if (!confirmed.value || busy.value) return
  busy.value = true
  dialogError.value = ''
  try {
    info.value = await api<Overview>(
      'jenkins/grants',
      'POST',
      { confirmed: true, revision: settings.value!.revision, path: permitting.value },
      40000,
    )
    notice.value = permitting.value + ' 已允许构建'
    permitting.value = ''
  } catch (e) {
    dialogError.value = reason(e)
  } finally {
    busy.value = false
  }
}
async function revoke(path: string) {
  if (!confirm('将 ' + path + ' 改为只读？已提交的构建会继续运行。')) return
  busy.value = true
  error.value = ''
  try {
    await api('jenkins/grants/' + grantMap.value.get(path)!.id, 'DELETE')
    info.value!.grants = info.value!.grants.filter((g) => g.path !== path)
    notice.value = path + ' 已改为只读'
  } catch (e) {
    error.value = reason(e)
  } finally {
    busy.value = false
  }
}
async function submitted(run?: Run) {
  building.value = undefined
  tab.value = 'history'
  notice.value = run ? '' : '未收到提交结果，请先核对操作历史与 Jenkins 队列，避免重复构建。'
  await nextTick()
  if (run) runs.value?.prepend(run)
  else void runs.value?.load()
}
function up() {
  void browse(folder.value.split('/').slice(0, -1).join('/'))
}
function switchTab(value: typeof tab.value) {
  tab.value = value
  query.value = ''
  notice.value = ''
}
onMounted(init)
</script>
<template>
  <section class="stack jenkins">
    <div class="panel">
      <header class="wrap">
        <div class="row identity grow">
          <span class="glyph"><Workflow /></span>
          <div class="server">
            <h2>Jenkins 构建</h2>
            <small v-if="settings?.ready">{{ settings.username }} · {{ settings.url }}</small
            ><small v-else>{{ settings ? '尚未连接 Jenkins' : '加载中…' }}</small>
          </div>
        </div>
        <span class="tag" v-if="settings?.ready">{{ settings.online ? '在线配置' : '部署配置' }}</span>
        <button :disabled="!settings || busy" @click="configure"><Settings2 />连接设置</button>
      </header>
      <p v-if="settings?.locked" class="red">无法解密已保存的 Token，请检查密钥或重新配置连接。</p>
    </div>
    <div v-if="info" class="panel">
      <div class="tabs wrap">
        <button :class="{ selected: tab === 'jobs' }" @click="switchTab('jobs')">所有任务</button>
        <button :class="{ selected: tab === 'allowed' }" @click="switchTab('allowed')">
          <ShieldCheck />已授权 {{ info.grants.length }}
        </button>
        <button :class="{ selected: tab === 'history' }" @click="switchTab('history')">
          <History />操作历史{{ runs?.count ? ' · ' + runs.count + ' 进行中' : '' }}
        </button>
      </div>
      <p v-if="notice" class="notice" role="status">{{ notice }}</p>
      <p v-if="error && tab !== 'history'" role="alert" class="red">{{ error }}</p>
      <div v-show="tab === 'history'">
        <JenkinsRuns
          @local="emit('local', $event)"
          ref="runs"
          :key="info.settings.revision"
          :revision="info.settings.revision"
        />
      </div>
      <template v-if="tab !== 'history'">
        <div v-if="!settings?.ready" class="intro">
          <Workflow />
          <h2>连接内网 Jenkins</h2>
          <p>填入 Jenkins 地址、用户名和 API Token 后，可浏览任务并逐项开启构建。</p>
          <button class="primary" @click="configure">配置连接</button>
        </div>
        <template v-else>
          <div class="row wrap">
            <template v-if="tab === 'jobs'"
              ><button v-if="folder" class="icon" aria-label="上一级" @click="up"><ArrowLeft /></button>
              <button class="plain" @click="browse('')">根目录</button>
              <b v-if="folder" class="crumb">{{ folder }}</b></template
            >
            <i class="grow" />
            <input
              v-model.trim="query"
              aria-label="搜索 Jenkins 任务"
              :placeholder="tab === 'jobs' ? '搜索当前目录' : '搜索已授权任务'"
            />
            <button
              class="icon"
              v-if="tab === 'jobs'"
              aria-label="刷新任务"
              :disabled="listing"
              @click="browse(folder)"
            >
              <RefreshCw />
            </button>
          </div>
          <small>默认只读。授权只对完整任务路径生效，文件夹和多分支项目需进入后选择具体任务。</small>
          <p v-if="listing && tab === 'jobs'" class="empty">正在读取 Jenkins 任务…</p>
          <p v-else-if="!visible.length" class="empty">
            {{
              query
                ? '没有匹配的任务'
                : tab === 'jobs'
                  ? '当前目录没有可见任务，请检查账号读取权限'
                  : '暂无构建授权，请在「所有任务」中选择任务'
            }}
          </p>
          <div class="entry" v-for="item in visible" :key="item.path">
            <div class="row grow identity">
              <component :is="item.kind === 'FOLDER' ? Folder : Workflow" class="type" />
              <div class="server">
                <button
                  class="plain folder-link"
                  v-if="item.kind === 'FOLDER'"
                  @click="browse(item.path)"
                >
                  {{ name(item.path) }}<ChevronRight />
                </button>
                <b v-else>{{ name(item.path) }}</b>
                <small>{{ item.path }}{{ linked(item.path) ? ' · ' + linked(item.path) : '' }}</small>
              </div>
            </div>
            <div class="row wrap actions">
              <template v-if="grantMap.has(item.path)">
                <button :disabled="busy" @click="revoke(item.path)">撤销授权</button>
                <button
                  class="primary"
                  :disabled="item.kind !== 'JOB' || busy"
                  @click="building = grantMap.get(item.path)"
                >
                  <Play />发起构建
                </button>
              </template>
              <template v-else-if="item.kind === 'JOB'">
                <small>只读</small>
                <button :disabled="busy" @click="authorize(item.path)"><ShieldCheck />授权构建</button>
              </template>
              <small v-else>{{
                item.kind === 'FOLDER' ? '目录' : item.kind === 'DISABLED' ? '不可构建' : '暂不支持'
              }}</small>
            </div>
          </div>
        </template>
      </template>
    </div>
    <p v-else-if="error" role="alert" class="red">{{ error }}</p>
  </section>
  <Modal v-if="editor" title="Jenkins 连接设置" @close="close">
    <form class="stack" autocomplete="off" @submit.prevent="change('save')">
      <label
        >Jenkins 地址<input
          required
          :disabled="busy"
          type="url"
          v-model.trim="editor.url"
          maxlength="512"
          placeholder="https://jenkins.intra/jenkins"
      /></label>
      <label
        >Jenkins 用户名<input required :disabled="busy" v-model.trim="editor.username" maxlength="128"
      /></label>
      <label
        >API Token<input
          type="password"
          :disabled="busy"
          maxlength="1024"
          v-model.trim="editor.token"
          autocomplete="new-password"
          :required="
            !settings?.ready || editor.username !== settings.username || editor.url !== settings.url
          "
          :placeholder="
            settings?.ready ? '原连接测试可留空，修改连接须重填' : '填写用户安全页生成的令牌'
          "
      /></label>
      <small>建议使用 HTTPS。Token 加密保存在工作台数据库中，更新连接将清除现有构建授权。</small>
      <p v-if="tested" role="status">认证通过，可读取任务列表</p>
      <p v-if="dialogError" class="red" role="alert">{{ dialogError }}</p>
      <footer>
        <button v-if="settings?.online" type="button" :disabled="busy" @click="change('restore')">
          恢复部署配置
        </button>
        <button type="button" :disabled="busy" @click="change('test')">测试连接</button>
        <button class="primary" :disabled="busy || !editor.token">保存连接</button>
      </footer>
    </form></Modal
  >
  <Modal v-if="permitting" title="授权 Jenkins 构建" @close="close">
    <div class="stack">
      <b class="path">{{ permitting }}</b>
      <p>
        将使用 {{ settings?.username }} 触发此任务。请核对流水线及下游是否会发布到生产环境。Jenkins
        仍需授予该账号 Job/Build 权限。
      </p>
      <label class="check"
        ><input v-model="confirmed" type="checkbox" />我已核对该任务，允许在工作台发起构建</label
      >
      <p v-if="dialogError" role="alert" class="red">{{ dialogError }}</p>
      <footer>
        <button :disabled="busy" @click="close">取消</button>
        <button class="primary" :disabled="!confirmed || busy" @click="allow">确认授权</button>
      </footer>
    </div>
  </Modal>
  <JenkinsBuild
    v-if="building && settings"
    :settings="settings"
    :grant="building"
    @close="building = undefined"
    @submitted="submitted"
  />
</template>
<style scoped>
.jenkins {
  overflow-wrap: anywhere;
}
.identity {
  min-width: 0;
  gap: 13px;
}
.server {
  min-width: 0;
  display: grid;
  gap: 6px;
}
.server small {
  overflow-wrap: anywhere;
}
.glyph {
  width: 44px;
  height: 44px;
  border-radius: 13px;
  display: grid;
  place-items: center;
  flex: none;
  background: var(--tint);
  color: var(--blue);
}
.glyph svg {
  width: 23px;
  height: 23px;
}
.tag,
.notice,
.path {
  background: var(--tint);
  color: var(--blue);
  padding: 7px 10px;
  border-radius: 8px;
  font-size: 13px;
  overflow-wrap: anywhere;
}
.entry {
  display: flex;
  align-items: center;
  gap: 15px;
  border-top: 1px solid var(--line);
  padding-top: 15px;
}
.type {
  color: var(--blue);
  flex: none;
}
.actions {
  flex-shrink: 0;
}
.folder-link {
  justify-self: start;
  font-weight: 600;
  padding: 0;
  min-height: auto;
  white-space: normal;
  text-align: left;
  overflow-wrap: anywhere;
}
.crumb {
  max-width: 100%;
}
.intro {
  display: flex;
  align-items: center;
  flex-direction: column;
  text-align: center;
  gap: 15px;
  padding: 42px 10px;
}
.intro > svg {
  width: 44px;
  height: 44px;
  color: var(--blue);
}
input {
  max-width: 100%;
}
.tabs button {
  font-size: 13px;
}
@container (max-width:540px) {
  .entry {
    flex-direction: column;
    align-items: stretch;
  }
  .actions {
    justify-content: flex-end;
  }
  .identity {
    flex-basis: 100%;
  }
  .tabs {
    gap: 5px;
  }
  .tabs button {
    padding: 0 7px;
  }
  .tabs svg {
    display: none;
  }
}
</style>
