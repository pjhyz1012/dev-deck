<script setup lang="ts">
import { computed, ref } from 'vue'
import { Plus, Pencil, Trash2, Copy, Download, Database, FileCode2 } from '@lucide/vue'
import { uid, type Workspace } from '../model'
import { languages, type Snippet, download } from '../operations'
import { serverMode } from '../api'
import Modal from './Modal.vue'
const props = defineProps<{ workspace: Workspace; seed: string }>()
const emit = defineEmits<{ load: [sql: string]; message: [text: string]; consumed: [] }>()
const query = ref('')
const selected = ref('')
const list = computed(() =>
  (props.workspace.scripts || []).filter((item) =>
    (item.title + ' ' + languages[item.language] + ' ' + item.body)
      .toLowerCase()
      .includes(query.value.trim().toLowerCase()),
  ),
)
const current = computed(() => list.value.find((i) => i.id === selected.value) || list.value[0])
const draft = ref<Snippet>()
const remove = ref(false)
const code = ref<HTMLTextAreaElement>()
function edit(item?: Snippet) {
  draft.value = item
    ? { ...item }
    : {
        id: uid(),
        title: '',
        body: props.seed,
        language: props.seed ? 'sql' : 'sh',
        updated: Date.now(),
      }
  emit('consumed')
}
if (props.seed) edit()
function save() {
  const item = draft.value
  if (!item?.title.trim() || !item.body.trim()) return
  const next = [
    { ...item, title: item.title.trim(), updated: Date.now() },
    ...(props.workspace.scripts || []).filter((s) => s.id !== item.id),
  ]
  if (next.length > 100 || JSON.stringify({ ...props.workspace, scripts: next }).length > 2000000)
    return emit('message', '已达到工作台容量限制，请精简脚本或工作台数据')
  props.workspace.scripts = next
  selected.value = item.id
  query.value = ''
  draft.value = undefined
}
function erase() {
  props.workspace.scripts = props.workspace.scripts?.filter((i) => i.id !== current.value?.id)
  remove.value = false
}
async function copy() {
  if (!current.value) return
  try {
    await navigator.clipboard.writeText(current.value.body)
    emit('message', '已复制脚本')
  } catch {
    code.value?.select()
    emit('message', '已选中脚本，请手动复制')
  }
}
</script>
<template>
  <article class="panel">
    <header class="wrap">
      <h2>
        <FileCode2 />脚本库 <em>{{ workspace.scripts?.length || 0 }} / 100</em>
      </h2>
      <button class="primary" @click="edit()"><Plus />新建脚本</button>
    </header>
    <small>仅保存文本，不在服务器执行脚本。脚本会进入工作台备份，勿保存密码、令牌或客户数据。</small>
    <div class="split">
      <div class="stack">
        <input type="search" aria-label="搜索脚本" v-model="query" placeholder="搜索名称、类型或内容" />
        <div class="choices">
          <button
            v-for="item in list"
            :key="item.id"
            :class="{ selected: current?.id === item.id }"
            @click="selected = item.id"
          >
            {{ item.title }}<small>{{ languages[item.language] }}</small>
          </button>
        </div>
      </div>
      <div class="stack" v-if="current">
        <div class="row wrap">
          <b class="grow">{{ current.title }}</b
          ><button class="icon" aria-label="编辑脚本" @click="edit(current)"><Pencil /></button
          ><button class="icon" aria-label="删除脚本" @click="remove = true"><Trash2 /></button>
        </div>
        <small
          >{{ languages[current.language] }} · 更新于
          {{ new Date(current.updated).toLocaleString('zh-CN') }}</small
        >
        <textarea
          spellcheck="false"
          readonly
          aria-label="脚本内容"
          ref="code"
          :value="current.body"
          rows="14"
        />
        <div class="row wrap">
          <button @click="copy"><Copy />复制脚本</button>
          <button @click="download(current.body, 'devdeck-script.' + current.language)">
            <Download />下载脚本
          </button>
          <button v-if="current.language === 'sql' && serverMode" @click="emit('load', current.body)">
            <Database />载入查询
          </button>
        </div>
      </div>
      <p v-else class="empty">{{ query ? '没有匹配的脚本' : '创建第一份常用脚本，便于复制和复用。' }}</p>
    </div>
  </article>
  <Modal v-if="draft" title="脚本编辑" @close="draft = undefined">
    <form class="stack" @submit.prevent="save">
      <label>脚本名称<input required maxlength="80" v-model="draft.title" /></label>
      <label
        >脚本类型<select v-model="draft.language">
          <option v-for="(name, k) in languages" :value="k" :key="k">{{ name }}</option>
        </select></label
      >
      <label
        >脚本正文<textarea
          v-model="draft.body"
          maxlength="12000"
          required
          rows="11"
          spellcheck="false"
        />
      </label>
      <small>最多 12,000 字符。仅保存已检查、无敏感信息的脚本。</small>
      <footer>
        <button type="button" @click="draft = undefined">取消</button
        ><button type="submit" class="primary" :disabled="!draft.title.trim() || !draft.body.trim()">
          保存脚本
        </button>
      </footer>
    </form>
  </Modal>
  <Modal v-if="remove && current" title="删除脚本" @close="remove = false">
    <p>确定删除「{{ current.title }}」？</p>
    <footer>
      <button @click="remove = false">取消</button
      ><button class="danger" @click="erase">确认删除</button>
    </footer>
  </Modal>
</template>
<style scoped>
.split {
  display: grid;
  gap: 20px;
  grid-template-columns: minmax(180px, 1fr) minmax(0, 2.3fr);
}
.split > .stack {
  min-width: 0;
  gap: 10px;
}
.choices {
  display: grid;
  gap: 7px;
  max-height: 54vh;
  overflow: auto;
}
.choices button {
  display: grid;
  text-align: left;
  justify-items: start;
  justify-content: stretch;
  overflow-wrap: anywhere;
  padding: 10px;
  gap: 2px;
}
textarea {
  font-family: monospace;
  min-width: 0;
}
@container (max-width:640px) {
  .split {
    grid-template-columns: minmax(0, 1fr);
  }
  .choices {
    max-height: 165px;
  }
}
</style>
