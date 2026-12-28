<script setup lang="ts">
import { computed, ref } from 'vue'
import { Circle, CheckCircle2, Trash2, Plus, Pencil, Check, BookOpen } from '@lucide/vue'
import { uid, toggleTask, type Task } from '../model'
const props = defineProps<{ tasks: Task[]; compact?: boolean }>()
defineEmits<{ incident: [id: string] }>()
const title = ref('')
const edit = ref('')
const draft = ref('')
const filter = ref('全部')
const items = computed(() => {
  const list = [...props.tasks].sort((a, b) => Number(a.done) - Number(b.done))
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
    <div v-for="item in items" :key="item.id" class="task row">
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
        >
          <CheckCircle2 v-if="item.done" /><Circle v-else /><span>{{ item.title }}</span>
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
  </div>
</template>
