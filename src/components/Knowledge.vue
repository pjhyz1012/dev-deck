<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import {
  BookOpen,
  Code2,
  FileText,
  Star,
  Copy,
  Pencil,
  Trash2,
  Sparkles,
  Search,
  Plus,
  Eye,
} from '@lucide/vue'
import Modal from './Modal.vue'
import { serverMode } from '../api'
import { uid, type Workspace } from '../model'
import {
  languages,
  blankArticle,
  parseTags,
  searchArticles,
  validLibrary,
  references,
  type Article,
  type Language,
} from '../knowledge'
import { renderKnowledge } from '../renderKnowledge'

const props = defineProps<{ workspace: Workspace; seed?: Article }>()
const emit = defineEmits<{
  message: [text: string]
  ask: [question: string, context: string]
  consumed: []
}>()
const list = computed(() => props.workspace.knowledge || [])
const query = ref('')
const kind = ref('')
const tag = ref('')
const favorites = ref(false)
const selected = ref('')
const tags = computed(() => [...new Set(list.value.flatMap((a) => a.tags))].sort())
const results = computed(() =>
  searchArticles(
    list.value.filter(
      (a) =>
        (!favorites.value || a.favorite) &&
        (!tag.value || a.tags.includes(tag.value)) &&
        (!kind.value || (kind.value === 'code' ? a.language !== 'markdown' : a.language === kind.value)),
    ),
    query.value,
  ),
)
const current = computed(() => results.value.find((a) => a.id === selected.value) || results.value[0])
const rendered = computed(() =>
  current.value ? renderKnowledge(current.value.body, current.value.language) : '',
)
const fallback = ref('')
const draft = ref<Article>()
const tagInput = ref('')
const preview = ref(false)
const error = ref('')
let original = ''
const asking = ref(false)
const question = ref('')
const lookup = ref('')
const picked = ref<string[]>([])
const sources = computed(() =>
  picked.value.map((id) => list.value.find((a) => a.id === id)).filter((a): a is Article => !!a),
)
const candidates = computed(() =>
  searchArticles(list.value, lookup.value).filter((a) => !picked.value.includes(a.id)),
)
function edit(a: Article) {
  draft.value = { ...a, tags: [...a.tags] }
  tagInput.value = a.tags.join(' ')
  original = JSON.stringify([draft.value, tagInput.value])
  preview.value = false
  error.value = ''
}
watch(
  () => props.seed,
  (a) => {
    if (a) {
      edit(a)
      emit('consumed')
    }
  },
  { immediate: true },
)
function create(lang: Language) {
  edit(blankArticle(uid(), lang))
}
function cancel() {
  if (JSON.stringify([draft.value, tagInput.value]) === original || confirm('放弃未保存的修改？'))
    draft.value = undefined
}
function reset() {
  query.value = tag.value = kind.value = ''
  favorites.value = false
}
function save() {
  if (!draft.value) return
  const item = {
    ...draft.value,
    title: draft.value.title.trim(),
    tags: parseTags(tagInput.value),
    updated: Date.now(),
  }
  const next = [item, ...list.value.filter((a) => a.id !== item.id)]
  if (!item.title || !item.body.trim()) {
    error.value = '标题和正文不能为空'
    return
  }
  if (item.tags.length > 10 || item.tags.some((t) => t.length > 24)) {
    error.value = '标签最多 10 个，每个不超过 24 字'
    return
  }
  if (!validLibrary(next)) {
    error.value = '知识库容量不足，最多 200 篇，含格式共 80 万字符'
    return
  }
  if (JSON.stringify({ ...props.workspace, knowledge: next }).length > 1950000) {
    error.value = '工作台容量不足，请先备份并精简内容'
    return
  }
  props.workspace.knowledge = next
  reset()
  selected.value = item.id
  draft.value = undefined
  emit('message', '已更新知识库')
}
function remove(a: Article) {
  if (!confirm('删除「' + a.title + '」？')) return
  props.workspace.knowledge = list.value.filter((item) => item.id !== a.id)
  if (!tags.value.includes(tag.value)) tag.value = ''
}
async function copy(a: Article) {
  try {
    await navigator.clipboard.writeText(a.body)
    emit('message', '已复制正文')
  } catch {
    fallback.value = a.body
  }
}
function ask() {
  picked.value = current.value ? [current.value.id] : []
  lookup.value = query.value
  question.value = ''
  asking.value = true
}
function prepare() {
  if (!sources.value.length || !question.value.trim()) return
  const q = question.value.trim()
  asking.value = false
  emit('ask', q, references(sources.value, q))
}
</script>
<template>
  <section class="stack library">
    <header class="wrap">
      <h2><BookOpen />个人知识库</h2>
      <small>{{ list.length }} / 200</small><i />
      <button v-if="serverMode" :disabled="!list.length" @click="ask"><Sparkles />知识库问答</button>
      <button @click="create('sql')"><Code2 />新建片段</button>
      <button class="primary" @click="create('markdown')"><Plus />新建文档</button>
    </header>
    <div class="row wrap">
      <div class="find row">
        <Search /><input
          v-model="query"
          maxlength="120"
          type="search"
          aria-label="搜索知识库"
          placeholder="搜索标题、标签或正文"
        />
      </div>
      <select aria-label="知识类型" v-model="kind">
        <option value="">全部类型</option>
        <option value="markdown">文档</option>
        <option value="code">全部片段</option>
        <template v-for="(name, id) in languages" :key="id"
          ><option v-if="id !== 'markdown'" :value="id">{{ name }}</option></template
        >
      </select>
      <select aria-label="筛选标签" v-model="tag">
        <option value="">全部标签</option>
        <option v-for="t in tags" :key="t">{{ t }}</option>
      </select>
      <button :class="{ selected: favorites }" :aria-pressed="favorites" @click="favorites = !favorites">
        <Star />只看收藏
      </button>
    </div>
    <section v-if="!list.length" class="panel welcome">
      <BookOpen />
      <h2>把常用资料放在手边</h2>
      <p>写一篇 Markdown 文档，保存常用命令，或从日志中心的排查记录整理一篇解决方案。</p>
      <div class="row wrap">
        <button @click="create('sql')">保存 SQL</button
        ><button @click="create('bash')">保存 Shell 命令</button>
      </div>
    </section>
    <section class="panel" v-else-if="!current">
      <p>没有匹配的资料</p>
      <button @click="reset">清除筛选</button>
    </section>
    <div v-else class="columns">
      <section class="panel shelf">
        <header>
          <h2>资料列表</h2>
          <small>共 {{ results.length }} 篇</small>
        </header>
        <div class="items">
          <button
            v-for="a in results"
            :key="a.id"
            class="item"
            :class="{ selected: current.id === a.id }"
            @click="selected = a.id"
          >
            <span class="row"
              ><FileText v-if="a.language === 'markdown'" /><Code2 v-else />{{ languages[a.language]
              }}<i /><Star v-if="a.favorite" class="gold"
            /></span>
            <strong>{{ a.title }}</strong>
            <small>{{
              a.tags.map((t) => '#' + t).join(' · ') || new Date(a.updated).toLocaleDateString()
            }}</small>
          </button>
        </div>
      </section>
      <article class="panel reader">
        <header class="wrap">
          <small
            >{{ languages[current.language] }} · {{ new Date(current.updated).toLocaleString() }}</small
          ><i />
          <button
            class="icon"
            :aria-label="current.favorite ? '取消收藏资料' : '收藏资料'"
            @click="current.favorite = !current.favorite"
          >
            <Star :class="{ gold: current.favorite }" />
          </button>
          <button class="icon" aria-label="复制正文" title="复制正文" @click="copy(current)">
            <Copy />
          </button>
          <button class="icon" aria-label="编辑资料" title="编辑资料" @click="edit(current)">
            <Pencil />
          </button>
          <button class="icon" aria-label="删除资料" title="删除资料" @click="remove(current)">
            <Trash2 />
          </button>
        </header>
        <h1>{{ current.title }}</h1>
        <div class="row wrap" v-if="current.tags.length">
          <button class="chip" v-for="t in current.tags" :key="t" @click="tag = t"># {{ t }}</button>
        </div>
        <div :key="current.id" class="prose" v-html="rendered"></div>
      </article>
    </div>
    <Modal v-if="draft" title="编辑知识" class="wide" @close="cancel">
      <form
        class="stack"
        @submit.prevent="save"
        @keydown.ctrl.enter.prevent="save"
        @keydown.meta.enter.prevent="save"
      >
        <div class="row wrap">
          <input
            aria-label="资料标题"
            class="grow"
            maxlength="120"
            placeholder="资料标题"
            required
            v-model="draft.title"
          />
          <select aria-label="资料格式" v-model="draft.language">
            <option v-for="(name, id) in languages" :key="id" :value="id">{{ name }}</option>
          </select>
        </div>
        <input
          aria-label="资料标签"
          maxlength="260"
          placeholder="标签，用空格或逗号分隔"
          v-model="tagInput"
        />
        <header class="wrap">
          <div class="row">
            <button type="button" :class="{ selected: !preview }" @click="preview = false">
              <Pencil />编辑正文
            </button>
            <button type="button" :class="{ selected: preview }" @click="preview = true">
              <Eye />预览
            </button>
          </div>
          <small>{{ draft.body.length }} / 50000</small>
        </header>
        <div
          v-if="preview"
          class="prose paper"
          v-html="renderKnowledge(draft.body, draft.language)"
        ></div>
        <textarea
          v-else
          aria-label="资料正文"
          class="paper"
          spellcheck="false"
          maxlength="50000"
          v-model="draft.body"
          :placeholder="
            draft.language === 'markdown'
              ? '输入 Markdown 正文，支持标题、表格、列表和代码块'
              : '粘贴代码或命令，仅做存储和展示'
          "
        ></textarea>
        <small>资料随工作台明文保存和备份，请移除凭据。Ctrl / ⌘ + Enter 保存。</small>
        <p v-if="error" class="red" role="alert">{{ error }}</p>
        <footer>
          <button type="button" @click="cancel">取消</button><button class="primary">保存资料</button>
        </footer>
      </form>
    </Modal>
    <Modal v-if="fallback" title="手动复制" @close="fallback = ''">
      <small>浏览器无法直接访问剪贴板，请选择下方正文复制。</small>
      <textarea
        aria-label="复制原文"
        rows="10"
        readonly
        :value="fallback"
        @focus="($event.target as HTMLTextAreaElement).select()"
      />
    </Modal>
    <Modal v-if="asking" title="知识库问答" @close="asking = false">
      <form class="stack" @submit.prevent="prepare">
        <label
          >要解决的问题<textarea
            v-model="question"
            maxlength="1800"
            rows="3"
            placeholder="例如：订单回调超时应先验证哪些配置？"
          />
        </label>
        <strong>引用资料 · {{ picked.length }} / 4</strong>
        <label class="check" v-for="a in sources" :key="a.id"
          ><input type="checkbox" v-model="picked" :value="a.id" />{{ a.title }}</label
        >
        <input
          type="search"
          v-model="lookup"
          aria-label="检索引用资料"
          placeholder="搜索其他相关文档或片段"
          maxlength="120"
        />
        <div class="choices">
          <label class="check" v-for="a in candidates" :key="a.id"
            ><input type="checkbox" v-model="picked" :value="a.id" :disabled="picked.length >= 4" />{{
              a.title
            }}</label
          >
        </div>
        <small>仅提取勾选的资料，长文会截取片段。下一步可核对、修改，确认后才发送给模型。</small>
        <footer>
          <button class="primary" :disabled="!question.trim() || !picked.length">核对引用内容</button>
        </footer>
      </form>
    </Modal>
  </section>
</template>
<style scoped>
.library {
  container: knowledge / inline-size;
  min-width: 0;
  overflow-wrap: anywhere;
}
.find {
  flex: 1 1 220px;
  min-width: 0;
  padding: 0 12px;
  background: var(--paper);
  border: 1px solid var(--line);
  border-radius: 9px;
  color: var(--muted);
}
.find input[type='search'] {
  flex: 1;
  min-width: 0;
  background: transparent;
  border: 0;
  color: var(--fg);
  padding-inline: 0;
}
.library select {
  max-width: 100%;
}
.columns {
  display: grid;
  grid-template-columns: minmax(265px, 29%) minmax(0, 1fr);
  gap: 16px;
  align-items: start;
}
.shelf,
.reader {
  gap: 14px;
}
.items,
.choices {
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  max-height: 62vh;
  overflow: auto;
  gap: 7px;
}
.choices {
  max-height: 23vh;
  gap: 14px;
}
.item {
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  text-align: left;
  padding: 13px;
  line-height: 1.5;
  border-color: transparent;
  background: var(--soft);
}
.item.selected {
  border-color: var(--blue);
  background: var(--tint);
}
.item span {
  font-size: 12px;
  color: var(--blue);
}
.item small {
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.gold {
  fill: #ffce62;
  color: #dc931f;
}
.chip {
  font-size: 12px;
  min-height: 26px;
  padding: 0 9px;
  border: none;
  background: var(--tint);
  color: var(--blue);
}
.welcome {
  padding: 50px 18px;
  text-align: center;
  align-items: center;
}
.welcome > svg {
  width: 36px;
  height: 36px;
  color: var(--blue);
}
.wide {
  width: min(900px, 95vw);
}
.grow {
  flex: 1 1 200px;
  min-width: 0;
}
.paper {
  height: clamp(180px, 39vh, 490px);
  overflow: auto;
}
textarea.paper {
  font:
    14px/1.7 ui-monospace,
    Consolas,
    monospace;
}
.reader {
  min-height: 440px;
}
.prose {
  line-height: 1.8;
  color: var(--text);
  min-width: 0;
  overflow-wrap: anywhere;
  overflow: auto;
}
.prose :deep(h1),
.prose :deep(h2),
.prose :deep(h3) {
  display: block;
  margin: 1em 0 0.55em;
  color: var(--fg);
  line-height: 1.45;
}
.prose :deep(p) {
  margin: 0 0 0.9em;
}
.prose :deep(a) {
  color: var(--blue);
}
.prose :deep(blockquote) {
  border-left: 3px solid var(--blue);
  margin: 1em 0;
  padding: 8px 16px;
  background: var(--soft);
}
.prose :deep(pre) {
  overflow: auto;
  padding: 15px;
  border-radius: 10px;
  background: var(--soft);
  border: 1px solid var(--line);
  margin: 4px 0 12px;
}
.prose :deep(code) {
  font:
    13px/1.7 ui-monospace,
    Consolas,
    monospace;
  background: var(--soft);
}
.prose :deep(table) {
  border-collapse: collapse;
}
.prose :deep(th),
.prose :deep(td) {
  border: 1px solid var(--line);
  padding: 7px 11px;
}
.prose :deep(th) {
  background: var(--soft);
}
.prose :deep(.hljs-keyword),
.prose :deep(.hljs-built_in),
.prose :deep(.hljs-name) {
  color: var(--blue);
  font-weight: 600;
}
.prose :deep(.hljs-string),
.prose :deep(.hljs-literal) {
  color: light-dark(#087957, #75e3b8);
}
.prose :deep(.hljs-comment) {
  color: var(--muted);
}
.prose :deep(.hljs-title),
.prose :deep(.hljs-number),
.prose :deep(.hljs-attr) {
  color: light-dark(#8640b5, #d4a0fc);
}
@container knowledge (max-width:730px) {
  .columns {
    grid-template-columns: minmax(0, 1fr);
  }
  .items {
    max-height: 29vh;
  }
  .reader {
    min-height: 230px;
  }
}
</style>
