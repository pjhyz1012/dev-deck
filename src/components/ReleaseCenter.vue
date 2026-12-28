<script setup lang="ts">
import { ref, computed, watch } from 'vue'
import {
  Rocket,
  Plus,
  RefreshCw,
  FileText,
  Sparkles,
  History,
  Trash2,
  Pencil,
  ClipboardCheck,
  GitCompareArrows,
} from '@lucide/vue'
import ReleaseEditor from './ReleaseEditor.vue'
import Modal from './Modal.vue'
import { api } from '../api'
import { uid, type Workspace } from '../model'
import { statuses, type Development } from '../development'
import {
  plan,
  validPlans,
  state,
  summary,
  states,
  transitions,
  transition,
  releaseContext,
  type Plan,
  type Target,
  type State,
  type Evidence,
  type Comparison,
} from '../releases'

const props = defineProps<{ workspace: Workspace; dev: Development }>()
const emit = defineEmits<{ message: [text: string]; projects: []; ask: [id: string, context: string] }>()
const plans = computed(() => props.workspace.releases || [])
const query = ref('')
const filter = ref('')
const selected = ref('')
const live = (p: Plan) =>
  p.targets.some((t) => ['active', 'waiting', 'failed'].includes(state(p, t.project)))
const visible = computed(() =>
  plans.value.filter(
    (p) =>
      (!filter.value || live(p) === (filter.value === 'ongoing')) &&
      [p.title, p.stage, ...p.targets.flatMap((t) => [t.name, t.from, t.to])]
        .join(' ')
        .toLowerCase()
        .includes(query.value.trim().toLowerCase()),
  ),
)
const current = computed(() => visible.value.find((p) => p.id === selected.value) || visible.value[0])
const first = computed(() => props.dev.project || props.dev.list[0])
const editor = ref<Plan>()
const action = ref<{ target: Target; next: State }>()
const comment = ref('')
const notes = ref<string>()
const error = ref('')
const planError = ref('')
const busy = ref(false)
const evidence = ref<Record<string, Evidence>>({})
const locked = computed(() => current.value?.history.some((e) => e.state === 'active'))
const ready = computed(
  () => current.value?.checks.every((c) => c.done) && !!current.value.rollback.trim(),
)
const progress = computed(() => current.value?.checks.filter((c) => c.done).length || 0)
const actionLabels: Record<State, string> = {
  waiting: '待发布',
  active: '记录开始',
  done: '记录成功',
  failed: '记录失败',
  reverted: '记录回滚',
  cancelled: '取消发布',
}
function reset() {
  evidence.value = {}
  error.value = ''
}
watch(() => current.value?.id, reset)
function closeEditor() {
  editor.value = undefined
  planError.value = ''
}
function create() {
  if (!first.value) return
  if (plans.value.length >= 100) {
    emit('message', '最多保存 100 个计划，请先备份并清理旧计划')
    return
  }
  editor.value = plan(uid(), first.value)
}
function save(p: Plan) {
  const next = [p, ...plans.value.filter((v) => v.id !== p.id)]
  if (!validPlans(next)) throw Error('计划字段无效，请检查项目、检查项和发布记录')
  if (JSON.stringify({ ...props.workspace, releases: next }).length > 1980000)
    throw Error('工作台容量不足，请先备份并精简数据')
  props.workspace.releases = next
  selected.value = p.id
}
function edited(p: Plan) {
  try {
    save(p)
    planError.value = ''
    editor.value = undefined
    query.value = filter.value = ''
    reset()
  } catch (e) {
    planError.value = (e as Error).message
  }
}
function remove(p: Plan) {
  if (confirm('删除计划「' + p.title + '」及其发布历史？此操作不会影响实际服务。')) {
    props.workspace.releases = plans.value.filter((v) => v.id !== p.id)
  }
}
function project(t: Target) {
  return props.dev.list.find((p) => p.id === t.project && p.revision === t.revision)
}
function path(t: Target) {
  return 'projects/' + encodeURIComponent(t.project) + '/release/'
}
async function verify(t: Target) {
  const build = await api<{ number: number; result: string }>(
    path(t) + 'build/' + t.build + '?revision=' + t.revision,
  )
  if (String(build.number) !== t.build) throw Error('返回的构建号不一致')
  return build.result
}
async function refresh(p: Plan) {
  if (busy.value) return
  busy.value = true
  reset()
  try {
    await Promise.all(
      p.targets.map(async (t) => {
        const config = project(t)
        if (!config) return
        const item: Evidence = {}
        const readGit = async () => {
          if (!config.gitlabId || !props.dev.connections.gitlab) {
            item.gitError = '未配置 GitLab'
            return
          }
          try {
            const params = new URLSearchParams({ from: t.from, to: t.to, revision: String(t.revision) })
            item.comparison = await api<Comparison>(path(t) + 'compare?' + params)
          } catch (e) {
            item.gitError = (e as Error).message
          }
        }
        const readBuild = async () => {
          if (!t.build) return
          try {
            item.result = await verify(t)
          } catch (e) {
            item.buildError = (e as Error).message
          }
        }
        await Promise.all([readGit(), readBuild()])
        evidence.value[t.project] = item
      }),
    )
  } finally {
    busy.value = false
  }
}
function change(t: Target, next: State) {
  comment.value = error.value = ''
  action.value = { target: t, next }
}
async function confirmAction() {
  if (!action.value || busy.value || !current.value) return
  const { target: t, next } = action.value
  const p = current.value
  busy.value = true
  error.value = ''
  try {
    if (next === 'active' && !project(t)) throw Error('项目已更改或删除，请先核对计划')
    let result = ''
    if (next === 'active' && t.build) {
      const item = evidence.value[t.project] || {}
      delete item.result
      delete item.buildError
      evidence.value[t.project] = item
      try {
        result = await verify(t)
        evidence.value[t.project].result = result
      } catch (e) {
        evidence.value[t.project].buildError = (e as Error).message
        throw e
      }
    }
    save(transition(p, t, next, comment.value, result))
    action.value = undefined
    filter.value = ''
  } catch (e) {
    error.value = (e as Error).message
  } finally {
    busy.value = false
  }
}
function write(id: string, text?: string) {
  const p = plans.value.find((p) => p.id === id)
  if (!p) return
  selected.value = id
  query.value = filter.value = ''
  notes.value = text === undefined ? p.notes : [p.notes, text].filter(Boolean).join('\n\n')
  error.value = ''
}
function selectPlan(id: string) {
  query.value = filter.value = ''
  selected.value = id
}
defineExpose({ write, selectPlan })
function saveNotes() {
  if (notes.value === undefined || notes.value.length > 6000) return
  try {
    save({ ...current.value, notes: notes.value.trim() })
    notes.value = undefined
  } catch (e) {
    error.value = (e as Error).message
  }
}
</script>
<template>
  <section class="stack releases">
    <header class="wrap">
      <h2><Rocket />发布管理</h2>
      <small>仅记录进度，不执行部署或回滚</small><i />
      <button v-if="first" class="primary" @click="create" :disabled="busy"><Plus />新建计划</button>
      <button v-else @click="emit('projects')">前往开发中心</button>
    </header>
    <p v-if="dev.failure" class="red">{{ dev.failure }}</p>
    <div v-if="!plans.length" class="panel welcome">
      <Rocket />
      <h2>安排第一次发布</h2>
      <p>
        {{
          first
            ? '将本次上线的项目放进一个计划，逐项核对版本、构建和回滚方案。'
            : '请先在开发中心添加项目。'
        }}
      </p>
    </div>
    <template v-else>
      <div class="row wrap">
        <input
          type="search"
          placeholder="搜索计划、项目、环境或版本"
          aria-label="搜索发布计划"
          v-model="query"
          :disabled="busy"
        />
        <select aria-label="筛选发布进度" v-model="filter" :disabled="busy">
          <option value="">全部进度</option>
          <option value="ongoing">待处理</option>
          <option value="ended">已结束</option>
        </select>
      </div>
      <div v-if="current" class="columns">
        <div class="panel shelf">
          <header>
            <h2>发布计划</h2>
            <small>{{ visible.length }} 个</small>
          </header>
          <div class="items">
            <button
              v-for="p in visible"
              :key="p.id"
              :disabled="busy"
              :class="{ selected: current.id === p.id }"
              @click="selected = p.id"
            >
              <span class="row"
                ><b :class="{ red: p.stage === 'PROD' }">{{ p.stage }}</b
                ><i />{{ summary(p) }}</span
              >
              <strong>{{ p.title }}</strong>
              <small
                >{{ new Date(p.scheduled).toLocaleString('zh-CN') }} ·
                {{ p.targets.length }} 个项目</small
              >
            </button>
          </div>
        </div>
        <div class="stack main">
          <section class="panel">
            <header class="wrap">
              <h2>{{ current.title }}</h2>
              <i />
              <button
                class="icon"
                v-if="!locked && current.targets.some((t) => state(current, t.project) === 'waiting')"
                aria-label="编辑计划"
                :disabled="busy"
                @click="editor = current"
              >
                <Pencil />
              </button>
              <button class="icon" aria-label="删除计划" :disabled="busy" @click="remove(current)">
                <Trash2 />
              </button>
            </header>
            <div class="row wrap">
              <strong :class="{ red: current.stage === 'PROD' }">{{ current.stage }}</strong> ·
              {{ new Date(current.scheduled).toLocaleString('zh-CN') }} · {{ summary(current) }}
            </div>
            <div class="row wrap">
              <button :disabled="busy" @click="refresh(current)">
                <RefreshCw />{{ busy ? '核对中…' : '核对版本与构建' }}
              </button>
              <button :disabled="busy" @click="write(current.id)"><FileText />发布说明</button>
              <button
                :disabled="busy"
                @click="emit('ask', current.id, releaseContext(current, evidence))"
              >
                <Sparkles />AI 发布分析
              </button>
            </div>
            <p v-if="current.notes" class="block">{{ current.notes }}</p>
          </section>
          <section class="panel">
            <header>
              <h2><ClipboardCheck />发布前检查</h2>
              <small>{{ progress }} / {{ current.checks.length }}</small>
            </header>
            <progress :value="progress" :max="current.checks.length"></progress>
            <label class="check" v-for="(c, index) in current.checks" :key="index"
              ><input
                type="checkbox"
                :checked="c.done"
                :disabled="busy || locked"
                @change="c.done = !c.done"
              />{{ c.label }}</label
            >
            <strong>回滚方案</strong>
            <p class="block">{{ current.rollback || '请在编辑计划中补充回滚方案。' }}</p>
          </section>
          <section class="panel" v-for="t in current.targets" :key="t.project">
            <header class="wrap">
              <h2><GitCompareArrows />{{ t.name }}</h2>
              <b :class="{ red: state(current, t.project) === 'failed' }">{{
                states[state(current, t.project)]
              }}</b>
            </header>
            <div class="row wrap">
              <code>{{ t.from }}</code> → <code>{{ t.to }}</code><i />
              <small v-if="t.build"
                >Jenkins #{{ t.build }} ·
                {{ statuses[evidence[t.project]?.result || ''] || '待核对' }}</small
              >
              <small v-else>未关联构建 · 手动核实</small>
            </div>
            <p v-if="!dev.loading && !project(t)" class="red">
              项目配置已变更或删除，请更新或重建计划。原记录仍保留。
            </p>
            <p v-if="evidence[t.project]?.buildError" class="red">
              Jenkins · {{ evidence[t.project].buildError }}
            </p>
            <p v-if="evidence[t.project]?.gitError">GitLab · {{ evidence[t.project].gitError }}</p>
            <template v-for="diff in [evidence[t.project]?.comparison]">
              <details v-if="diff">
                <summary>
                  GitLab 差异 · {{ diff.commitCount }} 次提交 / {{ diff.fileCount }} 个文件
                </summary>
                <div class="diff">
                  <div>
                    <strong>提交摘要</strong>
                    <p v-for="(c, i) in diff.commits" :key="i">{{ c }}</p>
                  </div>
                  <div>
                    <strong>文件变更</strong>
                    <p v-for="(f, i) in diff.files" :key="i">{{ f }}</p>
                  </div>
                </div>
              </details>
              <p v-if="diff?.partial" class="red">
                差异可能不完整，提交和文件各显示前 25 条，请到 GitLab 复核。
              </p>
              <p v-if="diff?.sameRef" class="red">两个版本指向同一提交，请核实版本。</p>
            </template>
            <div class="row wrap" v-if="transitions[state(current, t.project)].length">
              <button
                v-for="next in transitions[state(current, t.project)]"
                :key="next"
                :disabled="busy || (next === 'active' && (!project(t) || !ready))"
                :class="{ primary: next === 'active' || next === 'done' }"
                @click="change(t, next)"
              >
                {{ actionLabels[next] }}
              </button>
            </div>
          </section>
          <section class="panel" v-if="current.history.length">
            <h2><History />发布历史</h2>
            <div v-for="(e, i) in [...current.history].reverse()" :key="i" class="entry">
              <small>{{ new Date(e.at).toLocaleString('zh-CN') }}</small>
              <strong
                >{{ current.targets.find((t) => t.project === e.project)?.name }} ·
                {{ states[e.state] }}</strong
              >
              <small v-if="e.state === 'active'">{{
                current.targets.find((t) => t.project === e.project)?.build
                  ? '登记时已核对关联构建成功'
                  : '未关联构建，人工确认'
              }}</small>
              <p v-if="e.note">{{ e.note }}</p>
            </div>
          </section>
        </div>
      </div>
      <p v-else class="empty">暂无匹配的发布计划</p>
    </template>
    <ReleaseEditor
      :save-error="planError"
      v-if="editor"
      :value="editor"
      :projects="dev.list"
      @close="closeEditor"
      @save="edited"
    />
    <Modal v-if="action && current" title="确认发布记录" @close="!busy && (action = undefined)">
      <form class="stack" @submit.prevent="confirmAction">
        <h2 :class="{ red: current.stage === 'PROD' }">
          {{ current.stage }} · {{ action.target.name }}
        </h2>
        <p>{{ action.target.from }} → {{ action.target.to }} · {{ actionLabels[action.next] }}</p>
        <p v-if="action.next === 'reverted'" class="block">{{ current.rollback }}</p>
        <p>请按实际操作结果记录。确认后只更新工作台，不会操作远端服务。</p>
        <small v-if="action.next === 'active'"
          >确认后锁定计划和检查项。{{
            action.target.build
              ? '将再次读取 Jenkins 构建，只有成功才能登记。'
              : '未关联 Jenkins，请确认已人工核实产物。'
          }}</small
        >
        <label
          >操作说明<textarea
            v-model="comment"
            rows="3"
            maxlength="500"
            :required="['failed', 'reverted', 'cancelled'].includes(action.next)"
            placeholder="失败、取消或回滚时请填写原因"
          />
        </label>
        <p class="red" v-if="error" role="alert">{{ error }}</p>
        <footer>
          <button type="button" :disabled="busy" @click="action = undefined">返回</button>
          <button class="primary" :disabled="busy">确认记录</button>
        </footer>
      </form>
    </Modal>
    <Modal v-if="notes !== undefined" title="发布说明" @close="notes = undefined">
      <label>说明与风险<textarea rows="12" v-model="notes" /></label>
      <small>请核实内容并移除敏感信息 · {{ notes.length }} / 6000</small>
      <p class="red" v-if="error" role="alert">{{ error }}</p>
      <footer>
        <button @click="notes = undefined">取消</button
        ><button class="primary" :disabled="notes.length > 6000" @click="saveNotes">保存说明</button>
      </footer>
    </Modal>
  </section>
</template>
<style scoped>
.releases {
  container: releases / inline-size;
  min-width: 0;
  overflow-wrap: anywhere;
}
.columns {
  display: grid;
  grid-template-columns: minmax(260px, 30%) minmax(0, 1fr);
  align-items: start;
  gap: 16px;
}
.main {
  min-width: 0;
  gap: 14px;
}
.panel {
  gap: 13px;
}
.welcome {
  align-items: center;
  text-align: center;
  padding: 45px 20px;
}
.welcome > svg {
  height: 36px;
  width: 36px;
  color: var(--blue);
}
input[type='search'] {
  flex: 1 1 200px;
}
.items {
  max-height: 66vh;
  overflow: auto;
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  gap: 8px;
}
.items button {
  display: grid;
  text-align: left;
  grid-template-columns: minmax(0, 1fr);
  gap: 9px;
  padding: 14px;
}
progress {
  width: 100%;
  height: 6px;
  accent-color: var(--blue);
}
code,
.block {
  border-radius: 8px;
  background: var(--soft);
  white-space: pre-wrap;
  padding: 10px;
  line-height: 1.6;
  font-size: 13px;
}
summary {
  color: var(--blue);
  cursor: pointer;
}
.diff {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px;
  font-size: 13px;
  line-height: 1.7;
  margin-top: 12px;
}
.entry {
  display: grid;
  gap: 6px;
  border-left: 3px solid var(--blue);
  padding-left: 12px;
}
@container releases (max-width:780px) {
  .columns,
  .diff {
    grid-template-columns: minmax(0, 1fr);
  }
  .items {
    max-height: 30vh;
  }
}
</style>
