<script setup lang="ts">
import { computed, onMounted, onBeforeUnmount, ref, nextTick } from 'vue'
import {
  Plus,
  GitBranch,
  Pencil,
  RefreshCw,
  ArrowUpRight,
  Terminal,
  Stethoscope,
  Trash2,
  GitCommitHorizontal,
  GitMerge,
  Blocks,
} from '@lucide/vue'
import { api } from '../api'
import { checkUrl } from '../model'
import Modal from './Modal.vue'

interface Project {
  id: string
  name: string
  gitlabId: string
  jobPath: string
  agentProject: string
  agentJob: string
  revision: number
}
interface Build {
  number: number
  result: string
  timestamp: number
  duration: number
  url: string
  taskId: number | null
}
interface Change {
  number: string
  title: string
  author: string
  date: string
  url: string
}
interface Diagnosis {
  taskId: number
  status: string
  report: string
  errorCode: string
}
interface Chunk {
  text: string
  next: number
  more: boolean
}

const services = { gitlab: 'GitLab', jenkins: 'Jenkins', agent: 'DevAgent' }
const tabs = {
  builds: { label: '最近构建', icon: Blocks },
  commits: { label: '最近提交', icon: GitCommitHorizontal },
  merges: { label: '待合并 MR', icon: GitMerge },
}
type Tab = keyof typeof tabs
const statuses: Record<string, string> = {
  SUCCESS: '成功',
  RUNNING: '运行中',
  FAILURE: '失败',
  ABORTED: '已中止',
  UNSTABLE: '不稳定',
  PENDING: '排队中',
  SUCCEEDED: '诊断完成',
  FAILED: '诊断失败',
  TIMED_OUT: '超时',
  PARTIAL: '部分完成',
  CANCELLED: '已取消',
}
const connections = ref({ gitlab: false, jenkins: false, agent: false })
const list = ref<Project[]>([])
const selected = ref('')
const project = computed(() => list.value.find((p) => p.id === selected.value))
const editor = ref<Project>()
const deleting = ref(false)
const submitting = ref(false)
const formError = ref('')
const loading = ref(true)
const failure = ref('')
const tab = ref<Tab>('builds')
const builds = ref<Build[]>([])
const changes = ref<Change[]>([])
const reason = computed(() => {
  const p = project.value
  if (!p) return ''
  const isBuild = tab.value === 'builds'
  if (!(isBuild ? p.jobPath : p.gitlabId))
    return isBuild ? '编辑项目并填写 Jenkins 任务路径' : '编辑项目并填写 GitLab 数字项目 ID'
  if (!(isBuild ? connections.value.jenkins : connections.value.gitlab))
    return isBuild
      ? '请在服务端配置 JENKINS_URL、JENKINS_USER 和 JENKINS_TOKEN'
      : '请在服务端配置 GITLAB_URL 和 GITLAB_TOKEN'
  return ''
})
function edit(p?: Project) {
  deleting.value = false
  formError.value = ''
  editor.value = p
    ? { ...p }
    : { name: '', id: '', gitlabId: '', jobPath: '', agentProject: '', agentJob: '', revision: 0 }
}
async function save(remove = false) {
  if (!editor.value || submitting.value) return
  const p = editor.value
  submitting.value = true
  formError.value = ''
  try {
    if (remove) {
      await api('projects/' + p.id + '?revision=' + p.revision, 'DELETE')
      selected.value = ''
    } else {
      if (!!p.agentJob !== !!p.agentProject || (p.agentJob && !p.jobPath))
        throw new Error('启用诊断时，请填全 Jenkins 任务路径及 DevAgent 的两个映射键')
      selected.value = (await api<Project>('projects', 'POST', p)).id
    }
    editor.value = undefined
    await init()
  } catch (e) {
    formError.value = (e as Error).message
  } finally {
    submitting.value = false
  }
}
let generation = 0
let refreshTimer: number
async function init() {
  loading.value = true
  failure.value = ''
  try {
    const [items, config] = await Promise.all([
      api<Project[]>('projects'),
      api<typeof connections.value>('connections'),
    ])
    list.value = items
    connections.value = config
    if (!project.value) selected.value = items[0]?.id || ''
    choose()
  } catch (e) {
    failure.value = (e as Error).message
    loading.value = false
  }
}
function choose() {
  tab.value = project.value?.jobPath ? 'builds' : 'commits'
  refresh()
}
async function refresh(key: Tab = tab.value, quiet = false) {
  const request = ++generation
  clearTimeout(refreshTimer)
  tab.value = key
  loading.value = !quiet
  failure.value = ''
  if (!quiet) {
    changes.value = []
    builds.value = []
  }
  try {
    if (reason.value || !project.value) return
    const base = 'projects/' + selected.value + '/'
    if (key === 'builds') {
      const result = await api<Build[]>(base + 'builds')
      if (request !== generation) return
      builds.value = result
      if (result.some((b) => b.result === 'RUNNING')) {
        refreshTimer = window.setTimeout(() => refresh('builds', true), 8000)
      }
    } else {
      const result = await api<Change[]>(base + 'git/' + key)
      if (request === generation) changes.value = result
    }
  } catch (e) {
    if (request === generation) failure.value = (e as Error).message
  } finally {
    if (request === generation) loading.value = false
  }
}

const current = ref<Build>()
const view = ref<'log' | 'diagnosis'>('log')
const busy = ref(false)
const error = ref('')
const log = ref('')
const follow = ref(true)
const logBox = ref<HTMLElement>()
const diagnosis = ref<Diagnosis>()
let offset = 0
let timer: number
let seq = 0
function close() {
  ++seq
  clearTimeout(timer)
  current.value = undefined
}
function open(build: Build, mode: 'log' | 'diagnosis') {
  close()
  current.value = build
  view.value = mode
  log.value = error.value = ''
  follow.value = true
  busy.value = false
  offset = 0
  diagnosis.value = undefined
  if (mode === 'log' || build.taskId) poll()
}
async function poll(submit = false) {
  const b = current.value
  if (!b || busy.value) return
  const attempt = ++seq
  clearTimeout(timer)
  busy.value = true
  error.value = ''
  const base = 'projects/' + selected.value + '/builds/' + b.number + '/'
  try {
    if (view.value === 'log') {
      const chunk = await api<Chunk>(base + 'log?start=' + offset)
      if (attempt !== seq) return
      if (chunk.next < offset) log.value = ''
      log.value = (log.value + chunk.text).slice(-250000)
      offset = chunk.next
      await nextTick()
      if (follow.value && logBox.value) logBox.value.scrollTop = logBox.value.scrollHeight
      if (chunk.more) timer = window.setTimeout(() => poll(), 2000)
    } else {
      const result = await api<Diagnosis>(
        base + 'diagnosis' + (submit ? '?revision=' + project.value!.revision : ''),
        submit ? 'POST' : 'GET',
      )
      if (attempt !== seq) return
      b.taskId = result.taskId
      diagnosis.value = result
      if (['PENDING', 'RUNNING'].includes(result.status)) timer = window.setTimeout(() => poll(), 3000)
    }
  } catch (e) {
    if (attempt === seq) error.value = (e as Error).message
  } finally {
    if (attempt === seq) busy.value = false
  }
}
onMounted(init)
onBeforeUnmount(() => {
  close()
  generation++
  clearTimeout(refreshTimer)
})
</script>
<template>
  <section class="stack development">
    <article class="panel stack">
      <header class="wrap">
        <h2>
          <GitBranch />我的项目 <em>{{ list.length }}</em>
        </h2>
        <button class="primary" @click="edit()"><Plus />新建项目</button>
      </header>
      <div v-if="list.length" class="row wrap">
        <select class="grow" aria-label="切换项目" v-model="selected" @change="choose">
          <option v-for="item in list" :key="item.id" :value="item.id">{{ item.name }}</option>
        </select>
        <button @click="edit(project)"><Pencil />编辑项目</button>
      </div>
      <div class="row wrap meta">
        <small>服务端配置</small>
        <span v-for="(name, key) in services" :key="key" :class="{ enabled: connections[key] }"
          >{{ name }} · {{ connections[key] ? '已配置' : '未配置' }}</span
        >
      </div>
    </article>
    <article class="panel stack">
      <header v-if="project" class="wrap">
        <div class="row wrap">
          <button
            v-for="(t, key) in tabs"
            :key="key"
            :class="{ selected: tab === key }"
            @click="refresh(key)"
          >
            <component :is="t.icon" />{{ t.label }}
          </button>
        </div>
        <button class="icon" aria-label="刷新列表" @click="refresh()"><RefreshCw /></button>
      </header>
      <p v-if="failure" role="alert" class="red">
        {{ failure }} <button @click="init">重新加载</button>
      </p>
      <p v-else-if="loading" class="empty">正在加载…</p>
      <div v-else-if="!project" class="welcome">
        <GitBranch />
        <h2>添加第一个项目</h2>
        <p>把代码提交、合并请求和构建日志放在一起。可以先填项目名称，再关联各个服务。</p>
        <button @click="edit()">添加项目</button>
      </div>
      <p v-else-if="reason" class="empty">{{ reason }}</p>
      <template v-else-if="tab === 'builds'">
        <p>Jenkins · {{ project.jobPath }}</p>
        <p v-if="!builds.length" class="empty">暂无构建记录</p>
        <div class="entry row wrap" v-for="b in builds" :key="b.number">
          <strong>#{{ b.number }}</strong>
          <em :class="b.result">{{ statuses[b.result] || b.result }}</em>
          <small
            >{{ new Date(b.timestamp).toLocaleString() }} · {{ Math.round(b.duration / 1000) }} 秒</small
          ><i />
          <button @click="open(b, 'log')"><Terminal />日志</button>
          <button
            v-if="b.taskId || b.result === 'FAILURE' || b.result === 'UNSTABLE'"
            @click="open(b, 'diagnosis')"
          >
            <Stethoscope />{{ b.taskId ? '查看诊断' : '诊断' }}
          </button>
          <a
            v-if="checkUrl(b.url)"
            :href="b.url"
            target="_blank"
            rel="noopener noreferrer"
            title="在 Jenkins 中打开"
            ><ArrowUpRight
          /></a>
        </div>
      </template>
      <template v-else>
        <p>GitLab · 项目 #{{ project.gitlabId }}</p>
        <p v-if="!changes.length" class="empty">暂无记录</p>
        <div class="entry row" v-for="c in changes" :key="c.number">
          <em>{{ c.number }}</em>
          <div class="grow">
            {{ c.title }}<small>{{ c.author }} · {{ new Date(c.date).toLocaleString() }}</small>
          </div>
          <a
            v-if="checkUrl(c.url)"
            :href="c.url"
            target="_blank"
            rel="noopener noreferrer"
            title="在 GitLab 中打开"
            ><ArrowUpRight
          /></a>
        </div>
      </template>
    </article>
    <Modal
      v-if="editor"
      :title="editor.id ? '编辑项目' : '新建项目'"
      @close="!submitting && (editor = undefined)"
    >
      <form class="stack" @submit.prevent="save(deleting)">
        <template v-if="!deleting">
          <label>项目名称<input autofocus required maxlength="100" v-model.trim="editor.name" /></label>
          <label
            >GitLab 项目 ID<input
              inputmode="numeric"
              pattern="[1-9][0-9]{0,18}"
              placeholder="数字 ID，例如 123"
              v-model.trim="editor.gitlabId"
          /></label>
          <label
            >Jenkins 任务路径<input
              maxlength="255"
              placeholder="如 team/service，不含 /job/ 前缀"
              v-model.trim="editor.jobPath"
          /></label>
          <div class="fields">
            <label
              >DevAgent 项目键<input
                maxlength="100"
                placeholder="projectKey"
                v-model.trim="editor.agentProject"
            /></label>
            <label
              >DevAgent 任务键<input maxlength="100" placeholder="jobKey" v-model.trim="editor.agentJob"
            /></label>
          </div>
          <p>仅名称必填。服务地址和令牌由服务端配置。更改任务映射会清除本项目的诊断关联。</p>
        </template>
        <p v-else>确定删除「{{ editor.name }}」和工作台中的诊断关联？远端仓库、构建与报告将保留。</p>
        <p class="red" role="alert" v-if="formError">{{ formError }}</p>
        <footer>
          <button type="button" v-if="editor.id && !deleting" class="plain red" @click="deleting = true">
            <Trash2 />删除
          </button>
          <i /><button
            type="button"
            @click="deleting ? (deleting = false) : (editor = undefined)"
            :disabled="submitting"
          >
            取消
          </button>
          <button :class="deleting ? 'danger' : 'primary'" :disabled="submitting">
            {{ deleting ? '确认删除' : '保存项目' }}
          </button>
        </footer>
      </form>
    </Modal>
    <Modal
      class="build-modal"
      v-if="current"
      :title="
        project?.name + ' · #' + current.number + (view === 'log' ? ' 构建日志' : ' DevAgent 诊断')
      "
      @close="close"
    >
      <template v-if="view === 'log'">
        <div class="row wrap">
          <label class="check"><input type="checkbox" v-model="follow" />跟随最新日志</label><i />
          <small>保留最近 25 万字符</small><button :disabled="busy" @click="poll()">刷新日志</button>
        </div>
        <pre ref="logBox">{{ log || (busy ? '正在读取…' : '暂无日志') }}</pre>
      </template>
      <p v-else-if="!connections.agent || !project?.agentJob">
        请先配置服务端 DEVAGENT_URL、DEVAGENT_KEY 和项目中的诊断映射。
      </p>
      <template v-else-if="current.taskId">
        <div class="row wrap">
          <em>任务 #{{ current.taskId }}</em
          >{{ diagnosis ? statuses[diagnosis.status] || diagnosis.status : '读取中…' }}
          {{ diagnosis?.errorCode }}<i /> <button :disabled="busy" @click="poll()">刷新诊断</button>
        </div>
        <pre v-if="diagnosis?.report">{{ diagnosis.report }}</pre>
      </template>
      <template v-else>
        <p>
          向 DevAgent 提交 {{ project.agentProject }} / {{ project.agentJob }} 的第
          {{ current.number }} 次构建。DevAgent 将按其配置读取日志并分析，可能调用模型。
        </p>
        <footer>
          <button class="primary" :disabled="busy" @click="poll(true)">确认发起诊断</button>
        </footer>
      </template>
      <p v-if="error" class="red" role="alert">{{ error }}</p>
    </Modal>
  </section>
</template>
<style scoped>
.meta span {
  color: var(--muted);
  font-size: 12px;
  background: var(--soft);
  padding: 5px 10px;
  border-radius: 6px;
}
.meta .enabled,
.SUCCESS {
  color: #09886b;
  background: #0aaa8519;
}
.FAILURE,
.UNSTABLE {
  color: var(--red);
  background: #ed59621c;
}
.welcome {
  margin: 32px auto;
  display: grid;
  justify-items: center;
  gap: 16px;
  text-align: center;
}
.welcome > svg {
  width: 54px;
  height: 54px;
  padding: 12px;
  border-radius: 16px;
  color: var(--blue);
  background: var(--tint);
}
.entry {
  border-top: 1px solid var(--line);
  padding-top: 14px;
}
.entry a {
  color: var(--blue);
  display: flex;
  padding: 8px;
}
.entry strong {
  min-width: 55px;
}
.development p {
  overflow-wrap: anywhere;
}
.build-modal {
  width: min(900px, 95vw);
}
pre {
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  overflow: auto;
  max-height: 55vh;
  background: #101c32;
  color: #e1ebff;
  padding: 18px;
  border-radius: 10px;
  line-height: 1.7;
  font-size: 13px;
  margin: 0;
}
</style>
