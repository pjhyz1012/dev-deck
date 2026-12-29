<script setup lang="ts">
import { computed, onBeforeUnmount, ref, nextTick, toRefs } from 'vue'
import {
  Plus,
  Sparkles,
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
  Workflow,
} from '@lucide/vue'
import { api } from '../api'
import { checkUrl } from '../model'
import Modal from './Modal.vue'
import BuildTrend from './BuildTrend.vue'
import ChangeDetails from './ChangeDetails.vue'
import { faultContext } from '../insights'
import type { ReviewTarget } from '../reviews'
import type { Change } from '../development'

import {
  type Project,
  type Build,
  type Development,
  statuses,
  duration,
  shortDate,
} from '../development'
const emit = defineEmits<{
  review: [target: ReviewTarget]
  local: [build: Build]
  jenkins: [path: string]
  ask: [kind: 'change' | 'fault', text: string]
}>()
const inspecting = ref<Change>()
function review(text: string) {
  inspecting.value = undefined
  emit('ask', 'change', text)
}
function troubleshoot() {
  if (!current.value || !project.value) return
  const report = view.value === 'diagnosis'
  const context = faultContext(
    project.value.name,
    current.value,
    builds.value,
    report ? diagnosis.value?.report || '' : log.value,
    report,
  )
  close()
  emit('ask', 'fault', context)
}
const props = defineProps<{ dev: Development }>()
const { list, selected, project, connections, tab, loading, failure } = toRefs(props.dev)
const builds = computed(() => props.dev.streams.builds)
const changes = computed(() => (tab.value === 'builds' ? [] : props.dev.streams[tab.value]))
const reason = computed(() => props.dev.reason(tab.value))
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
const editor = ref<Project>()
const deleting = ref(false)
const submitting = ref(false)
const formError = ref('')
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
    let target = ''
    if (remove) {
      await api('projects/' + p.id + '?revision=' + p.revision, 'DELETE')
    } else {
      if (!!p.agentJob !== !!p.agentProject || (p.agentJob && !p.jobPath))
        throw new Error('启用外部 DevAgent 诊断时，请填全 Jenkins 任务路径及 DevAgent 的两个映射键')
      target = (await api<Project>('projects', 'POST', p)).id
    }
    await props.dev.init(target)
    editor.value = undefined
  } catch (e) {
    formError.value = (e as Error).message
  } finally {
    submitting.value = false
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
  if (mode === 'diagnosis' && !build.taskId && (!connections.value.agent || !project.value?.agentJob))
    return emit('local', build)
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
defineExpose({ open })
onBeforeUnmount(close)
</script>
<template>
  <section class="stack development">
    <article class="panel project-head">
      <div class="row wrap">
        <GitBranch />
        <h2>
          我的项目<em>{{ list.length }}</em>
        </h2>
        <select
          v-if="list.length"
          class="grow"
          aria-label="切换项目"
          :value="selected"
          @change="dev.choose(($event.target as HTMLSelectElement).value)"
        >
          <option v-for="item in list" :key="item.id" :value="item.id">{{ item.name }}</option>
        </select>
        <i v-else />
        <button @click="emit('jenkins', project?.jobPath || '')">
          <Workflow />{{ project?.jobPath ? '发起构建' : '配置 Jenkins' }}
        </button>
        <button v-if="project" @click="edit(project)"><Pencil />编辑项目</button>
        <button class="primary" @click="edit()"><Plus />新建项目</button>
      </div>
      <div class="row wrap meta">
        <span v-for="(name, key) in services" :key="key" :class="{ enabled: connections[key] }"
          >{{ name }} · {{ connections[key] ? '已配置' : '未配置' }}</span
        >
        <small v-if="project?.jobPath">Jenkins / {{ project.jobPath }}</small
        ><small v-if="project?.gitlabId">GitLab / #{{ project.gitlabId }}</small>
      </div>
    </article>
    <article class="panel records">
      <header v-if="project" class="wrap">
        <div class="switches">
          <button
            v-for="(t, key) in tabs"
            :key="key"
            :class="{ selected: tab === key }"
            @click="tab = key"
          >
            <component :is="t.icon" />{{ t.label }}
          </button>
        </div>
        <button class="icon" aria-label="刷新列表" @click="dev.refresh(tab)"><RefreshCw /></button>
      </header>
      <p v-if="failure" role="alert" class="red">
        {{ failure }} <button @click="dev.init()">重新加载</button>
      </p>
      <p v-else-if="loading || dev.busy[tab]" class="empty">正在加载…</p>
      <div v-else-if="!project" class="welcome">
        <GitBranch />
        <h2>添加第一个项目</h2>
        <p>把代码提交、合并请求和构建日志放在一起。可以先填项目名称，再关联各个服务。</p>
        <button @click="edit()">添加项目</button>
      </div>
      <p v-else-if="reason" class="empty">{{ reason }}</p>
      <template v-else-if="tab === 'builds'">
        <div v-if="builds.length" class="build-history row wrap">
          <span>近 {{ builds.length }} 次构建</span>
          <div class="chronology">
            <button
              v-for="b in builds.slice().reverse()"
              :key="b.number"
              :class="b.result"
              :title="'#' + b.number + ' · ' + statuses[b.result]"
              :aria-label="'构建 #' + b.number + ' 日志'"
              @click="open(b, 'log')"
            ></button>
          </div>
          <small>成功率 {{ dev.rate === null ? '—' : dev.rate + '%' }}</small
          ><small :class="{ red: dev.alerts.length }">异常 {{ dev.alerts.length }}</small>
        </div>
        <BuildTrend :builds="builds" @open="open($event, 'log')" />
        <div v-if="builds.length" class="build-columns">
          <span>构建编号</span><span>状态</span><span>开始时间</span><span>耗时</span><span>操作</span>
        </div>
        <p v-if="!builds.length" class="empty">暂无构建记录</p>
        <div class="entry build-columns" v-for="b in builds" :key="b.number">
          <strong>#{{ b.number }}</strong>
          <span class="result" :class="b.result">{{ statuses[b.result] || b.result }}</span>
          <small :title="new Date(b.timestamp).toLocaleString()">{{ shortDate(b.timestamp) }}</small>
          <small>{{ b.result === 'RUNNING' ? '—' : duration(b.duration) }}</small>
          <div class="actions row">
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
        </div>
      </template>
      <template v-else>
        <p v-if="!changes.length" class="empty">暂无记录</p>
        <div class="entry row" v-for="c in changes" :key="c.number">
          <em>{{ c.number }}</em>
          <div class="grow">
            {{ c.title }}<small>{{ c.author }} · {{ new Date(c.date).toLocaleString() }}</small>
          </div>
          <button class="inspect" :aria-label="'分析变更 ' + c.number" @click="inspecting = c">
            变更分析
          </button>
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
    <ChangeDetails
      v-if="inspecting && project && tab !== 'builds'"
      :kind="tab"
      :change="inspecting"
      :project="project"
      @close="inspecting = undefined"
      @report="emit('review', $event)"
      @ask="review"
    />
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
          <p>本地诊断只需关联 Jenkins 任务。DevAgent 两个映射键可留空，更改映射会清除外部诊断关联。</p>
        </template>
        <p v-else>
          确定删除「{{ editor.name }}」及其环境配置、健康记录和诊断关联？远端仓库、构建与报告将保留。
        </p>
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
      <div
        v-if="view === 'diagnosis' && ['FAILURE', 'UNSTABLE'].includes(current.result)"
        class="row wrap"
      >
        <button @click="emit('local', current)"><Stethoscope />本地诊断</button
        ><small>在 DevDeck 内分析，无需外部服务</small>
      </div>
      <template v-if="view === 'log'">
        <div class="row wrap">
          <label class="check"><input type="checkbox" v-model="follow" />跟随最新日志</label><i />
          <small>保留最近 25 万字符</small><button :disabled="busy" @click="poll()">刷新日志</button>
        </div>
        <pre ref="logBox">{{ log || (busy ? '正在读取…' : '暂无日志') }}</pre>
      </template>
      <p v-else-if="!connections.agent || !project?.agentJob">
        读取外部报告需配置 DevAgent 连接及项目映射，仍可使用本地诊断。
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
      <footer v-if="view === 'log' ? log.trim() : diagnosis?.report">
        <button @click="troubleshoot"><Sparkles />AI 故障排查</button>
      </footer>
      <p v-if="error" class="red" role="alert">{{ error }}</p>
    </Modal>
  </section>
</template>
<style scoped>
.inspect {
  min-height: 30px;
  padding: 0 8px;
  font-size: 12px;
  flex: none;
}
.entry.row {
  flex-wrap: wrap;
}
.entry.row > .grow {
  min-width: min(100%, 110px);
}
.development {
  gap: 14px;
}
.project-head {
  gap: 12px;
}
.project-head select {
  min-width: min(210px, 100%);
  font-weight: 600;
}
.project-head h2 {
  margin-right: 9px;
}
.project-head svg {
  width: 16px;
}
.project-head .row > svg {
  color: var(--blue);
  width: 20px;
}
.meta span {
  display: flex;
  align-items: center;
  color: var(--muted);
  font-size: 12px;
  gap: 6px;
  margin-right: 6px;
}
.meta span:before {
  content: '';
  background: var(--muted);
  width: 7px;
  height: 7px;
  border-radius: 100%;
}
.meta .enabled:before {
  background: #16b691;
}
.meta small {
  overflow-wrap: anywhere;
  border-left: 1px solid var(--line);
  padding-left: 12px;
}
.records {
  gap: 0;
}
.records header {
  margin-bottom: 12px;
}
.build-history {
  background: var(--soft);
  border-radius: 9px;
  padding: 12px 16px;
  gap: 17px;
  font-size: 13px;
  color: var(--text);
  margin-bottom: 10px;
}
.chronology {
  display: flex;
  gap: 4px;
  flex: 1;
  min-width: min(190px, 100%);
}
.chronology button {
  flex: 1;
  padding: 0;
  min-height: 22px;
  border: none;
  border-radius: 3px;
  background: var(--status, var(--muted));
  opacity: 0.84;
}
.chronology button:hover {
  background: var(--status, var(--muted));
  opacity: 1;
  transform: translateY(-2px);
}
.build-columns {
  display: grid;
  grid-template-columns: 14% 17% 23% 16% 30%;
  color: var(--muted);
  font-size: 12px;
  padding: 12px 8px;
  align-items: center;
}
.build-columns > span:last-child {
  text-align: right;
  padding-right: 8px;
}
.build-columns strong {
  color: var(--fg);
  font-size: 14px;
  font-variant-numeric: tabular-nums;
}
.entry.build-columns {
  padding: 11px 8px;
}
.build-columns small {
  font-size: 13px;
  color: var(--text);
}
.actions {
  justify-content: flex-end;
  gap: 6px;
}
.actions button {
  font-size: 13px;
  min-height: 30px;
  gap: 5px;
  padding: 0 9px;
}
.actions button svg {
  width: 15px;
}
.actions button:nth-of-type(2) {
  color: var(--blue);
  background: var(--tint);
  border-color: transparent;
}
@container (max-width:790px) {
  .build-columns:not(.entry) {
    display: none;
  }
  .entry.build-columns {
    display: flex;
    gap: 10px;
    flex-wrap: wrap;
    padding: 12px 0;
  }
  .actions {
    margin-left: auto;
  }
  .switches button svg,
  .project-head .row > svg {
    display: none;
  }
  .build-history {
    gap: 9px;
  }
}
@container (max-width:480px) {
  .project-head .row > svg {
    display: none;
  }
  .project-head select {
    flex-basis: 100%;
    order: 1;
  }
  .project-head h2 {
    font-size: 14px;
    margin: 0;
  }
  .project-head button {
    font-size: 12px;
    padding: 0 6px;
    gap: 2px;
  }
  .project-head button svg {
    display: none;
  }
  .meta {
    gap: 6px;
  }
  .meta small {
    padding-left: 0;
    border: none;
  }
  .meta span {
    font-size: 11px;
  }
  .actions {
    flex-basis: 100%;
    justify-content: flex-start;
  }
  .build-columns small {
    font-size: 12px;
  }
  .switches button {
    padding: 0 7px;
  }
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
  padding: 14px 0;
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
