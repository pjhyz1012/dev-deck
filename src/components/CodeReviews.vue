<script setup lang="ts">
import { computed, ref, onMounted, watch } from 'vue'
import {
  GitPullRequest,
  History,
  RefreshCw,
  Trash2,
  ClipboardCheck,
  Sparkles,
  FileUp,
  FileText,
  ArrowRight,
  GitBranch,
} from '@lucide/vue'
import { api, ApiError } from '../api'
import { shortDate, type Development } from '../development'
import { summarize } from '../insights'
import {
  levels,
  areas,
  caption,
  reviewContext,
  type Review,
  type ReviewEntry,
  type GitKind,
  type ReviewTarget,
} from '../reviews'
import Modal from './Modal.vue'
const props = defineProps<{ dev: Development; target?: ReviewTarget; initialId?: string }>()
defineEmits<{ projects: []; ask: [text: string] }>()
const kind = ref<GitKind>(props.target?.kind || 'merges')
const source = ref(props.target?.kind === 'merges' ? '!' + props.target.ref : props.target?.ref || '')
const project = computed(() => props.dev.project)
const choices = computed(() => props.dev.streams[kind.value])
const gitProjects = computed(() => props.dev.list.filter((p) => p.gitlabId))
const gitError = computed(() => props.dev.reason(kind.value))
const patch = ref(''),
  importing = ref(false),
  error = ref(''),
  busy = ref('')
const entryList = ref<ReviewEntry[]>([]),
  offset = ref(0)
const current = ref<Review>()
const entry = computed(() => current.value?.entry)
const report = computed(() => current.value?.report)
const stats = computed(() => report.value && summarize(report.value))
const query = ref(''),
  level = ref(''),
  section = ref<'findings' | 'impact' | 'checks'>('findings')
const findings = computed(() =>
  report.value?.findings.filter((f) => !level.value || f.level === level.value),
)
const files = computed(() =>
  report.value?.files.filter((f) =>
    (f.path + ' ' + f.from).toLowerCase().includes(query.value.trim().toLowerCase()),
  ),
)
const valid = computed(() =>
  kind.value === 'merges'
    ? /^!?[1-9]\d{0,17}$/.test(source.value.trim())
    : /^[a-f\d]{6,64}$/i.test(source.value.trim()),
)
const pipeline: Record<string, string> = {
  success: '通过',
  failed: '失败',
  running: '运行中',
  canceled: '已取消',
  pending: '等待中',
  manual: '手动',
  skipped: '已跳过',
}
watch([kind, () => props.dev.selected], () => {
  source.value = ''
})
watch(
  choices,
  (rows) => {
    if (!source.value && rows.length) source.value = rows[0].number
  },
  { immediate: true },
)
function show(value: Review) {
  current.value = value
  section.value = value.report.findings.length ? 'findings' : 'impact'
  level.value = query.value = ''
}
async function work(hint: string, run: () => Promise<void>) {
  if (busy.value) return
  busy.value = hint
  error.value = ''
  try {
    await run()
  } catch (e) {
    const messages: Record<number, string> = {
      400: importing.value
        ? '请使用包含 diff --git 文件头与完整区块的 Git 差异。中文路径请使用 core.quotePath=false。'
        : '请核对项目、提交 SHA 或 MR 编号。',
      409: '项目、MR 或回归清单已更新，请刷新后重新核对。',
      413: '差异超出大小限制，请缩小范围后重试。',
      502: '未能读取 GitLab 变更，请核对权限与网络，也可手动导入差异。',
    }
    error.value = (e instanceof ApiError && messages[e.status]) || (e as Error).message
  } finally {
    busy.value = ''
  }
}
async function list(start = 0): Promise<void> {
  const rows = await api<ReviewEntry[]>('reviews?offset=' + start)
  if (!rows.length && start > 0) return list(start - 20)
  offset.value = start
  entryList.value = rows
}
async function open(id: string) {
  show(await api<Review>('reviews/' + id))
}
function create(input: ReviewTarget | { kind: 'patch'; patch: string }) {
  void work('正在分析变更…', async () => {
    const review = await api<Review>('reviews', 'POST', input, 60000)
    importing.value = false
    patch.value = ''
    show(review)
    await list()
  })
}
function generate() {
  if (project.value && valid.value)
    create({
      projectId: project.value.id,
      revision: project.value.revision,
      kind: kind.value,
      ref: source.value.trim().replace(/^!/, ''),
    })
}
function check(index: number, event: Event) {
  const value = current.value
  if (!value) return
  const selected = new Set(value.completed)
  const box = event.target as HTMLInputElement
  box.checked = selected.has(index)
  if (selected.has(index)) selected.delete(index)
  else selected.add(index)
  void work('保存回归进度…', async () => {
    const result = await api<Pick<Review, 'completed' | 'version'>>(
      'reviews/' + value.entry.id + '/checks',
      'PUT',
      { version: value.version, completed: [...selected] },
    )
    Object.assign(value, result)
  })
}
function remove() {
  const id = entry.value?.id
  if (!id || !confirm('删除此审查报告及回归记录？不会修改 GitLab。')) return
  void work('删除中…', async () => {
    await api('reviews/' + id, 'DELETE')
    current.value = undefined
    await list(offset.value)
  })
}
function toggleImport(value: boolean) {
  if (busy.value) return
  importing.value = value
  error.value = patch.value = ''
}
async function readFile(event: Event) {
  const file = (event.target as HTMLInputElement).files?.[0]
  if (!file) return
  patch.value = ''
  await work('读取文件…', async () => {
    if (file.size > 2048000) throw new Error('文件过大，请缩小变更范围。')
    const text = await file.text()
    if (text.length > 512000) throw new Error('差异超过 512000 字符，请缩小范围。')
    patch.value = text
  })
}
function read(id: string) {
  void work('读取审查报告…', async () => {
    current.value = undefined
    await open(id)
  })
}
defineExpose({ busy, read })
onMounted(async () => {
  if (props.target) {
    await work('读取历史…', () => list())
    create(props.target)
  } else
    await work('读取历史…', async () => {
      await list()
      const id = props.initialId || entryList.value[0]?.id
      if (id) await open(id)
    })
})
</script>

<template>
  <div class="stack research">
    <section class="panel">
      <header class="wrap">
        <div class="grow">
          <h2><GitPullRequest />GitLab 代码审查</h2>
          <small>只读分析提交和合并请求，审查结果保存在工作台。</small>
        </div>
        <button :disabled="!!busy" @click="toggleImport(true)"><FileUp />导入差异</button>
      </header>
      <template v-if="dev.connections.gitlab && gitProjects.length">
        <div class="fields review-input">
          <label
            >关联项目<select
              :value="dev.selected"
              :disabled="!!busy"
              @change="dev.choose(($event.target as HTMLSelectElement).value)"
            >
              <option v-if="!project?.gitlabId" disabled :value="dev.selected">选择项目</option>
              <option v-for="p in gitProjects" :key="p.id" :value="p.id">{{ p.name }}</option>
            </select></label
          >
          <label
            >变更类型<select v-model="kind" :disabled="!!busy">
              <option value="merges">合并请求</option>
              <option value="commits">代码提交</option>
            </select></label
          >
          <div class="recent">
            <span>最近变更</span>
            <div class="row">
              <small v-if="!project?.gitlabId">请先选择项目</small
              ><small v-else-if="dev.busy[kind]">读取 GitLab 中…</small>
              <small v-else-if="gitError" class="red grow">{{ gitError }}，也可手动导入。</small>
              <select
                v-else-if="choices.length"
                class="grow"
                aria-label="最近变更"
                :disabled="!!busy"
                :value="choices.find((c) => c.number === source)?.number || ''"
                @change="source = ($event.target as HTMLSelectElement).value"
              >
                <option value="" disabled>选择最近变更</option>
                <option v-for="c in choices" :key="c.number" :value="c.number">
                  {{ c.number }} · {{ c.title }}
                </option>
              </select>
              <small class="grow" v-else>暂无近期记录，可直接输入编号。</small>
              <button
                class="icon"
                aria-label="刷新变更"
                :disabled="!!busy || dev.busy[kind]"
                @click="dev.refresh(kind)"
              >
                <RefreshCw />
              </button>
            </div>
          </div>
          <label
            >{{ kind === 'merges' ? 'MR 编号' : '提交 SHA'
            }}<input
              v-model="source"
              :disabled="!!busy"
              :placeholder="kind === 'merges' ? '例如 !124' : '至少 6 位十六进制字符'"
          /></label>
          <button class="primary" :disabled="!!busy || !valid || !project?.gitlabId" @click="generate">
            开始审查
          </button>
        </div>
      </template>
      <div v-else-if="!dev.loading" class="row wrap">
        <small class="grow">{{
          dev.connections.gitlab
            ? '请先在开发中心填写项目的 GitLab ID。'
            : '尚未配置 GitLab，可以导入 Git 差异进行审查。'
        }}</small>
        <button v-if="dev.connections.gitlab" @click="$emit('projects')">关联项目</button>
      </div>
    </section>
    <p v-if="busy && !importing" role="status">{{ busy }}</p>
    <p v-if="error && !importing" role="alert" class="red">{{ error }}</p>
    <div class="columns">
      <article class="panel">
        <template v-if="current && entry && report && stats">
          <header class="wrap">
            <div class="grow">
              <small>{{ caption(entry) }} · {{ shortDate(entry.at) }} 生成</small>
              <h2>{{ entry.title || entry.ref }}</h2>
            </div>
            <button :disabled="!!busy || !entry.files" @click="$emit('ask', reviewContext(current))">
              <Sparkles />AI 评审建议
            </button>
            <button class="icon" aria-label="删除审查报告" :disabled="!!busy" @click="remove">
              <Trash2 />
            </button>
          </header>
          <div class="row wrap details" v-if="entry.sha">
            <GitBranch /><code :title="entry.sha">{{ entry.sha.slice(0, 12) }}</code
            ><small>{{ entry.author }}</small>
            <small v-if="entry.pipeline" :class="{ red: entry.pipeline === 'failed' }"
              >流水线 · {{ pipeline[entry.pipeline] || entry.pipeline }}</small
            >
          </div>
          <div class="comparison totals">
            <div>
              <small>变更文件</small><b>{{ entry.files }}</b>
            </div>
            <div>
              <small>可见差异行</small
              ><b
                ><span class="plus">+{{ stats.added }}</span>
                <span class="red">−{{ stats.removed }}</span></b
              >
            </div>
            <div>
              <small>回归进度</small><b>{{ current.completed.length }} / {{ entry.checks }}</b>
            </div>
          </div>
          <p
            v-if="report.limited || report.findingsLimited || report.impact.referencesLimited"
            class="red"
          >
            部分差异未展开或展示已达上限，请核对完整变更。
          </p>
          <div class="tabs report-tabs">
            <button :class="{ selected: section === 'findings' }" @click="section = 'findings'">
              审查发现 {{ entry.findings }}
            </button>
            <button :class="{ selected: section === 'impact' }" @click="section = 'impact'">
              影响范围
            </button>
            <button :class="{ selected: section === 'checks' }" @click="section = 'checks'">
              回归清单
            </button>
          </div>
          <template v-if="section === 'findings'">
            <div class="row wrap">
              <small class="grow">同类规则每个文件按增删方向各展示首个命中位置。</small>
              <select aria-label="筛选优先级" v-model="level">
                <option value="">全部优先级</option>
                <option v-for="(v, k) in levels" :key="k" :value="k">{{ v }}优先级</option>
              </select>
            </div>
            <div class="finding" v-for="(item, i) in findings" :key="i">
              <div class="row wrap">
                <span class="severity" :class="item.level">{{ levels[item.level] }}</span>
                <code class="grow">{{ item.path }}</code><small
                  >{{ item.removed ? '旧' : '新' }} L{{ item.line }}</small
                >
              </div>
              <p>{{ item.reason }}</p>
            </div>
            <small v-if="!findings?.length">{{
              level ? '该优先级暂无记录。' : '当前规则未匹配到问题，仍需人工核对完整变更。'
            }}</small>
          </template>
          <template v-else-if="section === 'impact'">
            <small>按路径推断模块。引用仅来自可见差异中的 Java 导入，未扫描整个仓库。</small>
            <details v-for="g in report.impact.groups" :key="g.module + ':' + g.area">
              <summary>
                {{ g.module === '.' ? '项目根目录' : g.module }} · {{ areas[g.area] }}
                <em>{{ g.paths.length }}</em>
              </summary>
              <code v-for="path in g.paths" :key="path">{{ path }}</code>
            </details>
            <template v-if="report.impact.references.length">
              <h3>变更文件间的引用</h3>
              <div class="row wrap" v-for="(link, i) in report.impact.references" :key="i">
                <code class="grow">{{ link.fromPath }} · L{{ link.line }}</code
                ><ArrowRight /><code class="grow">{{ link.toPath }}</code>
              </div>
            </template>
            <label>文件清单<input type="search" v-model="query" placeholder="按新旧路径筛选" /></label>
            <div class="row wrap" v-for="(file, i) in files" :key="i">
              <small>{{ file.action }}</small>
              <code class="grow">{{ file.from ? file.from + ' → ' : '' }}{{ file.path }}</code>
              <small v-if="file.incomplete">未完整统计</small>
              <template v-else
                ><b class="plus">+{{ file.added }}</b
                ><b class="red">−{{ file.removed }}</b></template
              >
            </div>
            <small v-if="!files?.length">{{
              entry.files ? '没有匹配的文件。' : '没有可分析的差异，请核对源变更。'
            }}</small>
          </template>
          <template v-else>
            <small>完成验证后手动勾选，工作台会保存进度。</small>
            <label v-for="(text, index) in report.impact.checks" :key="index" class="check task">
              <input
                type="checkbox"
                :checked="current.completed.includes(index)"
                :disabled="!!busy"
                @change="check(index, $event)"
              /><span>{{ text }}</span>
            </label>
            <small v-if="!entry.checks">暂无匹配的回归建议。</small>
          </template>
        </template>
        <div v-else class="welcome">
          <ClipboardCheck />
          <h2>{{ busy || '选择一次变更' }}</h2>
          <p>查看审查发现、涉及的模块和回归建议。</p>
        </div>
      </article>
      <section class="panel timeline">
        <header>
          <h2 class="grow"><History />审查历史</h2>
          <button
            class="icon"
            :disabled="!!busy"
            aria-label="刷新审查历史"
            @click="work('读取历史…', () => list())"
          >
            <RefreshCw />
          </button>
        </header>
        <small v-if="!entryList.length">还没有审查报告</small>
        <button
          v-for="item in entryList.slice(0, 20)"
          :key="item.id"
          :disabled="!!busy"
          class="item"
          :class="{ selected: item.id === entry?.id }"
          @click="work('读取审查报告…', () => open(item.id))"
        >
          <b>{{ caption(item) }}</b><span>{{ item.title }}</span
          ><small>{{ shortDate(item.at) }} · {{ item.files }} 个文件 · {{ item.findings }} 项发现</small>
        </button>
        <footer v-if="offset || entryList.length > 20">
          <button :disabled="!!busy || !offset" @click="work('读取历史…', () => list(offset - 20))">
            上一页</button
          ><i />
          <button
            :disabled="!!busy || entryList.length <= 20"
            @click="work('读取历史…', () => list(offset + 20))"
          >
            下一页
          </button>
        </footer>
      </section>
    </div>
    <Modal v-if="importing" title="导入 Git 差异" @close="toggleImport(false)">
      <p>可在项目目录中生成差异，或直接粘贴 Git 输出。请先移除密钥与业务数据。</p>
      <code>git -c core.quotePath=false diff HEAD &gt; changes.diff</code>
      <label
        >选择差异文件<input type="file" accept=".diff,.patch,.txt" :disabled="!!busy" @change="readFile"
      /></label>
      <label
        >差异内容<textarea
          v-model="patch"
          rows="8"
          placeholder="diff --git a/… b/…"
          :disabled="!!busy"
        />
      </label>
      <small
        >确认后差异将发送到 DevDeck
        服务端分析。仅保存文件路径、统计和规则结果，不保存源码或调用模型。最多 512000 字符，分析前 100
        个文件。</small
      >
      <p v-if="error" class="red" role="alert">{{ error }}</p>
      <footer>
        <button :disabled="!!busy" @click="toggleImport(false)">取消</button
        ><button
          class="primary"
          :disabled="!!busy || !patch.trim() || patch.length > 512000"
          @click="create({ kind: 'patch', patch })"
        >
          <FileText />{{ busy || '确认导入并审查' }}
        </button>
      </footer>
    </Modal>
  </div>
</template>
<style scoped src="../research.css"></style>
<style scoped>
.review-input {
  grid-template-columns: minmax(0, 1fr) minmax(0, 1fr);
  align-items: end;
}
.review-input label,
select,
input {
  min-width: 0;
  max-width: 100%;
}
h2 {
  overflow-wrap: anywhere;
  line-height: 1.5;
}
.details {
  color: var(--muted);
  font-size: 13px;
}
.totals {
  grid-template-columns: 1fr 1.35fr 1fr;
}
.plus {
  color: var(--green, #12936d);
}
.finding {
  border-top: 1px solid var(--line);
  padding-top: 14px;
}
.finding p {
  margin: 8px 0 0;
}
code {
  font-size: 13px;
  overflow-wrap: anywhere;
}
.severity {
  border-radius: 6px;
  background: var(--tint);
  color: var(--blue);
  padding: 4px 8px;
  font-size: 12px;
  font-weight: 600;
}
.HIGH {
  background: color-mix(in srgb, #e14853 11%, var(--paper));
  color: var(--red, #ce4251);
}
.MEDIUM {
  background: color-mix(in srgb, #e58e16 13%, var(--paper));
  color: color-mix(in srgb, #e58e16 68%, var(--fg));
}
summary {
  cursor: pointer;
  font-weight: 500;
}
details code {
  display: block;
  margin-top: 9px;
  color: var(--muted);
}
.task {
  line-height: 1.7;
  cursor: pointer;
}
.task input {
  flex-shrink: 0;
}
.task input:checked + span {
  color: var(--muted);
  text-decoration: line-through;
}
.recent {
  grid-column: 1/-1;
  display: grid;
  gap: 8px;
  min-width: 0;
  color: var(--text);
}
.recent .row {
  min-width: 0;
}
.totals .red {
  margin-left: 7px;
}
@container (min-width:790px) {
  .review-input {
    grid-template-columns: minmax(0, 1.3fr) 138px minmax(0, 1.5fr) minmax(0, 0.85fr) auto;
  }
  .recent {
    grid-column: auto;
  }
  .recent :deep(.grow) {
    min-width: 0;
  }
}
@container (max-width:420px) {
  .review-input {
    grid-template-columns: 100%;
  }
  article header .grow {
    flex-basis: 100%;
  }
  article header button.icon {
    margin-left: auto;
  }
  .totals {
    padding: 10px;
    gap: 5px;
  }
  .totals b {
    font-size: 15px;
  }
  .totals > div + div {
    padding-left: 7px;
  }
  .report-tabs button {
    font-size: 13px;
    padding: 0 5px;
  }
}
</style>
