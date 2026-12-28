<script setup lang="ts">
import { computed, ref } from 'vue'
import { Circle, CheckCircle2, Trash2, Plus, Pencil, Check, BookOpen, CalendarClock } from '@lucide/vue'
import Modal from './Modal.vue'
import { uid, toggleTask, type Task } from '../model'
const props = defineProps<{ tasks: Task[]; compact?: boolean; now: Date }>()
defineEmits<{ incident: [id: string] }>()
const title = ref('')
const edit = ref('')
const draft = ref('')
const timed = ref<Task>()
const deadline = ref('')
const focus = ref('')
function selectTask(id: string) {
  filter.value = '全部'
  focus.value = id
}
defineExpose({ selectTask })
function setTime(t: Task) {
  const date = new Date(t.dueAt || Date.now() + 3600000)
  deadline.value = new Date(+date - date.getTimezoneOffset() * 60000).toISOString().slice(0, 16)
  timed.value = t
}
function saveTime(clear = false) {
  if (!timed.value) return
  const task = timed.value
  const value = Date.parse(deadline.value)
  if (clear) {
    delete task.dueAt
    delete task.reminder
  } else {
    if (!Number.isFinite(value) || value <= 0) return
    if (value !== task.dueAt) delete task.reminder
    task.dueAt = value
  }
  timed.value = undefined
}
const filter = ref('全部')
const items = computed(() => {
  const list = [...props.tasks].sort(
    (a, b) =>
      Number(b.id === focus.value) - Number(a.id === focus.value) || Number(a.done) - Number(b.done),
  )
  if (props.compact) return list.slice(0, 4)
  return list.filter((t) => filter.value === '全部' || t.done === (filter.value === '已完成'))
})
function add() {
  if (!title.value.trim()) return
  props.tasks.unshift({ id: uid(), title: title.value.trim(), done: false })
  title.value = ''
  filter.value = '全部'
}
function update(t: Task) {
  if (!draft.value.trim()) return
  t.title = draft.value.trim()
  edit.value = ''
}
function beginEdit(item: Task) {
  edit.value = item.id
  draft.value = item.title
}
</script>
<template>
  <div class="tasklist">
    <div class="row" v-if="!compact">
      <button
        v-for="k in ['全部', '待完成', '已完成']"
        :key="k"
        :class="{ selected: filter === k }"
        @click="filter = k"
      >
        {{ k }}
      </button>
    </div>
    <div v-for="item in items" :key="item.id" class="task row" :class="{ focused: item.id === focus }">
      <template v-if="edit === item.id">
        <input
          aria-label="编辑待办"
          v-model="draft"
          maxlength="160"
          @keydown.enter="!$event.isComposing && update(item)"
          @keydown.esc="edit = ''"
        />
        <button class="icon" aria-label="确认修改" @click="update(item)"><Check /></button>
        <button class="plain" @click="edit = ''">取消</button>
      </template>
      <template v-else>
        <button
          class="plain grow"
          :class="{ done: item.done }"
          @click="toggleTask(item)"
          :aria-pressed="item.done"
          :aria-label="item.title"
        >
          <CheckCircle2 v-if="item.done" /><Circle v-else /><span
            >{{ item.title
            }}<small
              v-if="item.dueAt"
              class="due"
              :class="{ red: !item.done && item.dueAt <= now.getTime() }"
              >{{ !item.done && item.dueAt <= now.getTime() ? '已到期 · ' : ''
              }}{{
                new Date(item.dueAt).toLocaleString('zh-CN', {
                  month: 'numeric',
                  day: 'numeric',
                  hour: '2-digit',
                  minute: '2-digit',
                  hour12: false,
                })
              }}</small
            ></span
          >
        </button>
        <button
          v-if="item.incidentId"
          class="icon"
          :aria-label="'查看排查记录 ' + item.title"
          title="查看排查记录"
          @click="$emit('incident', item.incidentId)"
        >
          <BookOpen />
        </button>
        <button
          class="icon"
          :class="{ 'task-action': !item.dueAt }"
          :aria-label="'截止时间 ' + item.title"
          title="设置截止时间"
          @click="setTime(item)"
        >
          <CalendarClock />
        </button>
        <button class="icon task-action" aria-label="编辑待办" @click="beginEdit(item)">
          <Pencil />
        </button>
        <button
          class="icon task-action"
          aria-label="删除待办"
          @click="tasks.splice(tasks.indexOf(item), 1)"
        >
          <Trash2 />
        </button>
      </template>
    </div>
    <p v-if="!items.length" class="empty">暂无{{ filter === '全部' ? '' : filter }}待办</p>
    <form class="row add-task" @submit.prevent="add">
      <button class="icon" aria-label="添加待办"><Plus /></button>
      <input v-model="title" placeholder="添加待办，回车保存" maxlength="160" aria-label="新待办" />
    </form>
    <Modal v-if="timed" title="待办截止时间" @close="timed = undefined">
      <form class="stack" @submit.prevent="saveTime()">
        <strong>{{ timed.title }}</strong>
        <label
          >截止时间<input type="datetime-local" min="1970-01-02T00:00" v-model="deadline" required
        /></label>
        <small>到期且未完成时，消息中心会收到提醒。</small>
        <footer>
          <button v-if="timed.dueAt" type="button" @click="saveTime(true)">移除截止时间</button
          ><i /><button class="primary">保存时间</button>
        </footer>
      </form>
    </Modal>
  </div>
</template>
<style scoped>
.due {
  display: block;
  font-size: 12px;
  margin-top: 2px;
}
.focused {
  background: var(--tint);
  border-radius: 8px;
}
.task .grow {
  min-width: 0;
  overflow-wrap: anywhere;
}
</style>
