<script setup lang="ts">
import { computed, ref } from 'vue'
import { BookOpen, Plus, Trash2, Sparkles, SquareCheckBig } from '@lucide/vue'
import Modal from './Modal.vue'
import { serverMode } from '../api'
import { uid, toggleTask, linkTask, removeIncident, type Workspace } from '../model'
import { stages, type Stage } from '../environments'
import { type Incident, validIncident } from '../logs'

const props = defineProps<{ show: boolean; workspace: Workspace; project: string; stage: Stage }>()
const emit = defineEmits<{
  capture: [item: Incident]
  analyze: [item: Incident]
  message: [text: string]
}>()
const editing = ref<Incident>()
const search = ref('')
const all = ref(false)
const records = computed(() => props.workspace.incidents || [])
const results = computed(() =>
  records.value.filter(
    (r) =>
      (all.value || r.project === props.project) &&
      [r.title, r.cause, r.solution, r.stage, r.trace]
        .join(' ')
        .toLowerCase()
        .includes(search.value.trim().toLowerCase()),
  ),
)
function create(trace = '') {
  editing.value = {
    id: uid(),
    updated: Date.now(),
    project: props.project,
    title: '',
    stage: props.stage,
    trace,
    cause: '',
    solution: '',
    resolved: false,
  }
}
function open(item: Incident) {
  all.value = item.project !== props.project
  search.value = ''
  editing.value = { ...item }
}
const linked = computed(
  () => new Map(props.workspace.tasks.filter((t) => t.incidentId).map((t) => [t.incidentId, t])),
)
function follow(item: Incident) {
  if (linkTask(props.workspace, item)) emit('message', '已添加验证待办')
}
defineExpose({ create, open })
function save() {
  const item = editing.value
  if (!item || !validIncident(item)) return
  const rest = records.value.filter((r) => r.id !== item.id)
  if (rest.length >= 100) {
    emit('message', '最多保留 100 条排查记录，请先清理旧记录')
    return
  }
  props.workspace.incidents = [{ ...item, title: item.title.trim(), updated: Date.now() }, ...rest]
  editing.value = undefined
  emit('message', '已更新排查记录')
}
function remove(item: Incident) {
  if (
    confirm(
      '删除排查记录「' + item.title + '」？' + (linked.value.has(item.id) ? '关联待办将保留。' : ''),
    )
  )
    removeIncident(props.workspace, item.id)
}
</script>
<template>
  <section v-if="show" class="panel">
    <header class="wrap">
      <h2><BookOpen />排查记录</h2>
      <i /><button @click="create()"><Plus />新增记录</button>
    </header>
    <div class="row wrap">
      <input
        type="search"
        v-model="search"
        aria-label="检索排查记录"
        placeholder="搜索标题、TraceId、原因或方案"
      />
      <label class="check"><input type="checkbox" v-model="all" />全部项目</label>
    </div>
    <p v-if="!results.length" class="empty">暂无匹配记录</p>
    <article v-for="r in results" :key="r.id" class="case">
      <button class="entry" @click="editing = { ...r }">
        <small
          >{{ r.stage }} · {{ r.resolved ? '已解决' : '排查中' }} ·
          {{ new Date(r.updated).toLocaleString() }}
          {{ r.project !== project ? ' · 其他项目' : '' }}</small
        >
        <strong>{{ r.title }}</strong><span v-if="r.trace">TraceId · {{ r.trace }}</span>
        <span v-if="r.cause">原因 · {{ r.cause }}</span
        ><span v-if="r.solution">方案 · {{ r.solution }}</span>
      </button>
      <div class="row wrap">
        <label class="check" v-if="linked.has(r.id)"
          ><input
            type="checkbox"
            :checked="linked.get(r.id)?.done"
            @change="toggleTask(linked.get(r.id)!)"
          />{{ linked.get(r.id)?.done ? '验证待办已完成' : '验证待办未完成' }}</label
        >
        <button v-else @click="follow(r)"><SquareCheckBig />转为待办</button>
        <button @click="emit('capture', r)"><BookOpen />存入知识库</button>
        <button v-if="serverMode && r.project === project" @click="emit('analyze', r)">
          <Sparkles />AI 复核
        </button>
        <i />
        <button class="icon" :aria-label="'删除记录 ' + r.title" @click="remove(r)"><Trash2 /></button>
      </div>
    </article>
  </section>
  <Modal v-if="editing" title="排查记录" @close="editing = undefined">
    <form class="stack" @submit.prevent="save">
      <label
        >问题标题<input
          v-model="editing.title"
          required
          maxlength="120"
          placeholder="例如：订单回调间歇性超时"
      /></label>
      <div class="fields">
        <label
          >记录环境<select v-model="editing.stage">
            <option v-for="s in stages" :key="s">{{ s }}</option>
          </select></label
        >
        <label>TraceId<input v-model.trim="editing.trace" maxlength="128" /></label>
      </div>
      <label>原因与排查过程<textarea rows="3" maxlength="2000" v-model="editing.cause" /></label>
      <label>解决方案<textarea rows="3" maxlength="2000" v-model="editing.solution" /></label>
      <label class="check"
        ><input type="checkbox" v-model="editing.resolved" />标记已解决（需填写解决方案）</label
      >
      <small>这些字段将明文保存到工作台和备份。请移除敏感信息。</small>
      <p v-if="records.length >= 100 && !records.some((r) => r.id === editing?.id)" role="alert">
        最多保留 100 条记录，请先清理旧记录。
      </p>
      <footer>
        <button type="button" @click="editing = undefined">取消</button>
        <button class="primary" :disabled="!validIncident(editing)">保存记录</button>
      </footer>
    </form>
  </Modal>
</template>
<style scoped>
.case {
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  gap: 8px;
}
.case + .case {
  border-top: 1px solid var(--line);
  padding-top: 16px;
}
.entry {
  flex: 1;
  flex-direction: column;
  align-items: flex-start;
  padding: 14px;
  min-width: 0;
  text-align: left;
  overflow-wrap: anywhere;
  white-space: pre-wrap;
}
.entry span {
  color: var(--text);
  line-height: 1.65;
}
input[type='search'] {
  flex: 1;
  min-width: min(200px, 100%);
  max-width: 100%;
}
</style>
