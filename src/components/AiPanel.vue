<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import {
  Bot,
  Send,
  Pencil,
  Copy,
  NotebookPen,
  MessageCircle,
  GitCommitHorizontal,
  FileText,
  Terminal,
  ShieldCheck,
  ArrowLeft,
  RefreshCw,
} from '@lucide/vue'
import { api, ApiError } from '../api'
import {
  buildText,
  commitText,
  dailyText,
  draft,
  mask,
  modes,
  type Mode,
  type Session,
} from '../assistant'
import type { Development } from '../development'
import type { Task } from '../model'

const props = defineProps<{ session: Session; dev: Development; tasks: Task[] }>()
defineEmits<{ release: [text: string]; record: [text: string]; note: [text: string] }>()
const icons = { chat: MessageCircle, build: Terminal, commits: GitCommitHorizontal, daily: FileText }
const config = ref<{ enabled: boolean; model: string; origin: string; revision: string }>()
const configError = ref('')
const d = computed(() => props.session.draft)
const copied = ref(false)
const limit = 12000
const result = computed(() => (d.value.editing ? d.value.edited : d.value.answer))
const waiting = computed(() => props.dev.loading || props.dev.busy.commits || props.dev.busy.builds)
async function configure() {
  configError.value = ''
  try {
    config.value = await api('assistant')
  } catch (e) {
    configError.value = (e as Error).message
  }
}
onMounted(configure)

function setContext(text: string, hint = '') {
  const context = mask(text)
  d.value.context = context.slice(0, limit)
  d.value.hint = hint + (context.length > limit ? ' 资料已截取前 12000 个字符。' : '')
}
function select(mode: Mode, keepQuestion = false) {
  const dev = props.dev
  const state = draft(mode)
  if (keepQuestion) state.question = d.value.question
  props.session.draft = state
  copied.value = false
  if (mode === 'chat') return
  const project = dev.project?.name || ''
  if (mode === 'commits') {
    const changes = commitText(dev.reason('commits') ? [] : dev.streams.commits)
    setContext(
      changes ? project + ' · 默认分支\n' + changes : '',
      dev.reason('commits') ||
        (changes ? '最近 15 条以内的提交标题，未读取代码差异。' : '暂无提交，可手动粘贴摘要。'),
    )
  } else if (mode === 'daily') {
    const missing = [
      dev.reason('commits') ? 'GitLab' : '',
      dev.reason('builds') ? 'Jenkins' : '',
    ].filter(Boolean)
    setContext(
      dailyText(
        props.tasks,
        dev.reason('commits') ? [] : dev.streams.commits,
        dev.reason('builds') ? [] : dev.streams.builds,
        project,
      ),
      '按本机日期汇总待办与已加载的项目记录，不含随手记。' +
        (missing.length ? missing.join('、') + ' 暂不可用。' : ''),
    )
  } else {
    chooseBuild(dev.reason('builds') ? 0 : dev.alerts[0]?.number || 0)
  }
}
function chooseBuild(number: number) {
  const state = d.value
  state.build = number
  state.logAdded = false
  state.error = ''
  const build = props.dev.alerts.find((b) => b.number === number)
  setContext(
    build ? props.dev.project?.name + ' · ' + buildText(build) : '',
    build
      ? '可读取日志片段，或粘贴已脱敏的报错。'
      : props.dev.reason('builds') || '近期没有异常构建，可手动粘贴报错。',
  )
}
async function readLog() {
  const state = d.value
  if (state.busy || !state.build || state.logAdded) return
  const path = 'projects/' + props.dev.selected + '/builds/' + state.build + '/log?start='
  state.busy = '正在读取 Jenkins 日志…'
  state.error = ''
  try {
    let offset = 0,
      more = true,
      tail = '',
      truncated = false
    for (let i = 0; i < 4 && more; i++) {
      const chunk: { text: string; next: number; more: boolean } = await api(path + offset)
      const next = tail + chunk.text
      if (next.length > 6000) truncated = true
      tail = next.slice(-6000)
      more = chunk.more
      if (chunk.next <= offset) break
      offset = chunk.next
    }
    if (!tail.trim()) throw Error('暂无日志，请稍后再试')
    const label = more ? '部分日志，尚未读到末尾' : truncated ? '日志末尾 6000 字符' : '构建日志'
    const excerpt = mask('\n\n' + label + '\n' + tail)
    if (state.context.length + excerpt.length > limit) throw Error('资料过长，请先删减后再读取')
    state.logAdded = true
    state.context += excerpt
    state.hint = '已加入' + label + '，请核对并删除敏感内容。'
  } catch (e) {
    state.error = (e as Error).message
  } finally {
    state.busy = ''
  }
}
function preview() {
  const state = d.value
  state.question = mask(state.question.trim())
  state.context = mask(state.context.trim())
  if (state.context.length > limit || state.question.length > 2000) {
    state.error = '脱敏后超出字数限制，请精简内容'
    return
  }
  state.error = ''
  state.review = true
}
const errors: Record<number, string> = {
  400: '请求无效，请返回检查输入',
  404: '找不到模型接口，请核对模型接口前缀和名称',
  409: '模型配置有变动，请重新打开助手并核对发送目标',
  424: '模型网关拒绝访问，请检查密钥和模型权限',
  502: '未得到有效回答，请检查模型名称和网关返回格式',
  503: '请先在 AI 研发中心配置模型',
  504: '模型响应超时，请缩短资料后重试',
}
async function send() {
  const state = d.value
  if (!state.review || state.busy) return
  state.busy = '正在生成回答…'
  state.error = ''
  try {
    const { answer } = await api<{ answer: string }>(
      'assistant',
      'POST',
      {
        mode: state.mode,
        question: state.question,
        context: state.context,
        confirmed: true,
        revision: config.value?.revision,
      },
      100000,
    )
    state.answer = answer
    state.edited = answer
    state.review = false
    copied.value = false
  } catch (e) {
    state.error = (e instanceof ApiError && errors[e.status]) || (e as Error).message
  } finally {
    state.busy = ''
  }
}
function revise() {
  Object.assign(d.value, { answer: '', edited: '', editing: false, review: false, error: '' })
}
function edit() {
  d.value.editing = !d.value.editing
  copied.value = false
}
function follow() {
  const last = '上一轮问题\n' + d.value.question + '\n\n上一轮回答\n' + result.value
  const releaseId = d.value.releaseId
  const origin = d.value.incident
  select('chat')
  d.value.incident = origin
  d.value.releaseId = releaseId
  setContext(last, '仅引用上一轮问答，不重复附带原始资料。')
}
async function copy() {
  try {
    await navigator.clipboard.writeText(result.value)
    copied.value = true
  } catch {
    d.value.error = '浏览器不允许复制，请选择回答后手动复制。'
  }
}
</script>
<template>
  <section class="stack ai">
    <p v-if="configError" role="alert" class="red">
      {{ configError }} <button @click="configure">重试</button>
    </p>
    <p v-else-if="!config">正在检查模型配置…</p>
    <template v-else-if="!config.enabled">
      <div class="identity"><Bot /><b>尚未配置 AI 助手</b></div>
      <p>请在「AI 研发中心 → 模型设置」中配置模型地址、名称和密钥。</p>
      <small>支持兼容 Chat Completions 的内网模型。现有 DevAgent 诊断仍可从「工作概览」使用。</small>
    </template>
    <template v-else>
      <div class="identity">
        <Bot />
        <div>
          <b>{{ config.model }}</b><small>{{ config.origin }}</small>
        </div>
        <i />
        <button class="plain" :disabled="!!d.busy" @click="select('chat')">清空会话</button>
      </div>
      <template v-if="d.answer">
        <div class="question">{{ d.question }}</div>
        <header>
          <h2><Bot />{{ modes[d.mode] }}</h2>
          <button class="plain" @click="revise"><ArrowLeft />修改提问</button>
        </header>
        <textarea
          v-if="d.editing"
          v-model="d.edited"
          aria-label="编辑回答"
          rows="13"
          @input="copied = false"
        />
        <div v-else class="answer">{{ d.answer }}</div>
        <div class="row wrap actions">
          <button @click="follow"><MessageCircle />追问</button>
          <button @click="edit"><Pencil />{{ d.editing ? '查看原文' : '编辑回答' }}</button>
          <button @click="copy"><Copy />{{ copied ? '已复制' : '复制' }}</button>
          <button :disabled="!result.trim()" @click="$emit('note', result)">
            <NotebookPen />追加到随手记
          </button>
          <button v-if="d.releaseId" :disabled="!result.trim()" @click="$emit('release', result)">
            <Pencil />写入发布说明
          </button>
          <button v-if="d.incident" :disabled="!result.trim()" @click="$emit('record', result)">
            <Pencil />写入排查草稿
          </button>
        </div>
        <small>请核实 AI 回答。追加随手记或确认保存排查记录、发布说明后，内容会写入工作台。</small>
      </template>
      <template v-else-if="d.review">
        <header>
          <h2><ShieldCheck />发送预览</h2>
          <small>{{ modes[d.mode] }}</small>
        </header>
        <p>以下内容将发送到上方模型。已尝试隐藏常见凭证，请再次检查敏感信息。</p>
        <div class="answer preview">
          {{ d.question }}<template v-if="d.context">{{ '\n\n参考资料\n' + d.context }}</template>
        </div>
        <div class="row">
          <button :disabled="!!d.busy" @click="revise">返回修改</button><i />
          <button class="primary" :disabled="!!d.busy" @click="send"><Send />确认发送</button>
        </div>
      </template>
      <template v-else>
        <div class="modes">
          <button
            v-for="(name, key) in modes"
            :key="key"
            :disabled="!!d.busy || (key !== 'chat' && waiting)"
            :aria-pressed="d.mode === key"
            :class="{ selected: d.mode === key }"
            @click="d.mode !== key && select(key)"
          >
            <component :is="icons[key]" />{{ name }}
          </button>
        </div>
        <div class="row" v-if="d.mode === 'build' && d.build">
          <select
            aria-label="异常构建"
            :value="d.build"
            :disabled="!!d.busy"
            class="grow"
            @change="chooseBuild(Number(($event.target as HTMLSelectElement).value))"
          >
            <option v-for="b in dev.alerts" :key="b.number" :value="b.number">
              #{{ b.number }} · {{ b.result === 'FAILURE' ? '失败' : '不稳定' }}
            </option>
          </select>
          <button :disabled="!!d.busy || d.logAdded" @click="readLog">
            <Terminal />{{ d.logAdded ? '已读取日志' : '读取日志片段' }}
          </button>
        </div>
        <label
          >问题<textarea
            v-model="d.question"
            :disabled="!!d.busy"
            aria-label="问题"
            maxlength="2000"
            rows="3"
            placeholder="例如，如何定位接口响应慢的原因？"
          />
        </label>
        <header>
          <label for="ai-source">参考资料{{ d.mode === 'chat' ? '（选填）' : '' }}</label>
          <button
            v-if="d.mode !== 'chat'"
            class="plain"
            :disabled="!!d.busy || waiting"
            @click="select(d.mode, true)"
          >
            <RefreshCw />重置资料
          </button>
        </header>
        <textarea
          id="ai-source"
          aria-label="参考资料"
          v-model="d.context"
          :disabled="!!d.busy"
          :rows="d.mode === 'chat' ? 4 : 8"
          :maxlength="limit"
          placeholder="可粘贴或删改内容，请先移除敏感信息"
        />
        <small
          >{{ d.hint || '默认不附带项目数据、日志或随手记。' }} {{ d.context.length }} /
          {{ limit }}</small
        >
        <button
          class="primary"
          :disabled="!!d.busy || !d.question.trim() || (d.mode !== 'chat' && !d.context.trim())"
          @click="preview"
        >
          <ShieldCheck />预览发送内容
        </button>
        <small>会话只保留在当前页面，刷新、退出或切换项目后清空。</small>
      </template>
      <p v-if="d.busy" role="status">{{ d.busy }}</p>
      <p v-if="d.error" class="red" role="alert">{{ d.error }}</p>
    </template>
  </section>
</template>
<style scoped>
.ai {
  font-size: 14px;
  line-height: 1.6;
  overflow-wrap: anywhere;
}
.ai small {
  display: block;
  line-height: 1.6;
  white-space: normal;
}
.ai h2 {
  font-size: 15px;
}
.ai .plain {
  font-size: 12px;
  color: var(--blue);
}
.identity {
  display: flex;
  align-items: center;
  gap: 10px;
  background: linear-gradient(100deg, var(--ice), var(--sky));
  border-radius: 12px;
  padding: 12px 14px;
}
.identity svg {
  width: 26px;
  height: 26px;
  color: var(--blue);
}
.identity div {
  min-width: 0;
}
.identity button {
  flex: none;
}
.modes {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 8px;
}
.modes button {
  justify-content: flex-start;
  padding: 0 12px;
  min-height: 44px;
  gap: 8px;
  font-size: 13px;
}
.modes svg {
  color: var(--blue);
}
.ai textarea {
  width: 100%;
  line-height: 1.65;
}
.answer,
.question {
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  line-height: 1.85;
  padding: 14px;
  border-radius: 12px;
  background: var(--soft);
}
.question {
  color: var(--blue);
  background: var(--tint);
}
.answer {
  max-height: 46dvh;
  overflow: auto;
}
.preview {
  font-size: 13px;
}
.actions button {
  padding: 0 10px;
  font-size: 13px;
}
@media (max-width: 420px) {
  .modes button {
    padding: 0 6px;
    gap: 4px;
  }
  .ai button {
    font-size: 12px;
  }
  .identity {
    padding: 9px;
  }
  .identity svg {
    width: 20px;
  }
}
</style>
