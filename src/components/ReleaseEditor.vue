<script setup lang="ts">
import { computed, ref } from 'vue'
import { Plus, Trash2 } from '@lucide/vue'
import Modal from './Modal.vue'
import type { Project } from '../development'
import { stages } from '../environments'
import { target, validRef, validBuild, type Plan } from '../releases'

const props = defineProps<{ value: Plan; projects: Project[]; saveError: string }>()
const emit = defineEmits<{ save: [plan: Plan]; close: [] }>()
const draft = ref<Plan>(JSON.parse(JSON.stringify(props.value)))
const localTime = new Date(draft.value.scheduled)
const when = ref(new Date(+localTime - localTime.getTimezoneOffset() * 60000).toISOString().slice(0, 16))
const checks = ref(draft.value.checks.map((c) => c.label).join('\n'))
const cancelled = (id: string) =>
  draft.value.history.some((e) => e.project === id && e.state === 'cancelled')
const error = ref('')
const available = computed(() =>
  props.projects.filter((p) => !draft.value.targets.some((t) => t.project === p.id)),
)
function change(index: number, id: string) {
  const p = props.projects.find((p) => p.id === id)
  if (p) draft.value.targets[index] = target(p)
}
function save() {
  error.value = ''
  const p = draft.value
  const lines = checks.value
    .split('\n')
    .map((s) => s.trim())
    .filter(Boolean)
  if (
    !lines.length ||
    lines.length > 20 ||
    lines.some((s) => s.length > 100) ||
    new Set(lines).size !== lines.length
  ) {
    error.value = '请填写 1 至 20 项不重复的检查内容，每项最多 100 字'
    return
  }
  if (!p.title.trim() || !Number.isFinite(Date.parse(when.value)) || Date.parse(when.value) <= 0) {
    error.value = '请填写计划名称和有效时间'
    return
  }
  for (const t of p.targets) {
    if (cancelled(t.project)) continue
    const project = props.projects.find((v) => v.id === t.project)
    if (!project) {
      error.value = '关联项目已删除，请重新选择'
      return
    }
    if (!validRef(t.from) || !validRef(t.to) || t.from === t.to) {
      error.value = '请填写两个不同的版本、分支或提交号，支持字母、数字和 _ . / + @ -'
      return
    }
    if (!validBuild(t.build) || (t.build && !project.jobPath)) {
      error.value = '请核对构建号及项目的 Jenkins 任务路径'
      return
    }
    t.revision = project.revision
    t.name = project.name
  }
  emit('save', {
    ...p,
    title: p.title.trim(),
    scheduled: Date.parse(when.value),
    checks: lines.map((label) => ({ label, done: false })),
  })
}
</script>
<template>
  <Modal title="发布计划" class="editor" @close="emit('close')">
    <form class="stack" @submit.prevent="save">
      <label
        >计划名称<input
          v-model="draft.title"
          maxlength="100"
          required
          placeholder="例如：订单服务与网关联调"
      /></label>
      <div class="fields">
        <label
          >发布环境<select
            aria-label="发布环境"
            :disabled="!!draft.history.length"
            v-model="draft.stage"
          >
            <option v-for="s in stages" :key="s">{{ s }}</option>
          </select></label
        >
        <label>计划时间<input type="datetime-local" v-model="when" required /></label>
      </div>
      <header class="wrap">
        <h2>项目与版本</h2>
        <button
          type="button"
          :disabled="!available.length || draft.targets.length >= 8"
          @click="draft.targets.push(target(available[0]))"
        >
          <Plus />添加项目
        </button>
      </header>
      <template v-for="(t, i) in draft.targets" :key="t.project">
        <p v-if="cancelled(t.project)">{{ t.name }} · 已取消 · {{ t.from }} → {{ t.to }}</p>
        <div v-else class="target">
          <label
            >项目 {{ i + 1
            }}<select
              :aria-label="'发布项目 ' + (i + 1)"
              :value="t.project"
              @change="change(i, ($event.target as HTMLSelectElement).value)"
            >
              <option
                v-for="p in projects"
                :key="p.id"
                :value="p.id"
                :disabled="p.id !== t.project && !available.includes(p)"
              >
                {{ p.name }}
              </option>
            </select></label
          >
          <label
            >当前版本<input v-model.trim="t.from" placeholder="v1.0" maxlength="120" required
          /></label>
          <label
            >目标版本<input v-model.trim="t.to" placeholder="v1.1" maxlength="120" required
          /></label>
          <label
            >构建号<input v-model.trim="t.build" inputmode="numeric" maxlength="10" placeholder="可选"
          /></label>
          <button
            type="button"
            class="icon"
            :aria-label="'移除项目 ' + (i + 1)"
            :disabled="draft.targets.length === 1"
            @click="draft.targets.splice(i, 1)"
          >
            <Trash2 />
          </button></div
      ></template>
      <small
        >版本可填写 GitLab 分支、标签或提交号。构建号对应项目的 Jenkins
        任务，留空时需自行核实产物。</small
      >
      <label>发布前检查（每行一项）<textarea v-model="checks" rows="4" maxlength="2020" /></label>
      <label
        >回滚方案<textarea
          v-model="draft.rollback"
          maxlength="2000"
          rows="3"
          placeholder="列出回滚条件、恢复版本和验证步骤。开始前需补齐。"
        />
      </label>
      <small>保存时使用最新项目配置，并重置检查结果。所有内容随工作台明文保存，请移除凭据。</small>
      <p class="red" role="alert" v-if="error || saveError">{{ error || saveError }}</p>
      <footer>
        <button type="button" @click="emit('close')">取消</button
        ><button class="primary">保存计划</button>
      </footer>
    </form>
  </Modal>
</template>
<style scoped>
.editor {
  width: min(850px, 95vw);
}
.target {
  display: grid;
  grid-template-columns: minmax(0, 1.5fr) repeat(3, minmax(0, 1fr)) auto;
  align-items: end;
  gap: 10px;
}
label {
  min-width: 0;
}
input,
select {
  width: 100%;
}
@media (max-width: 700px) {
  .target,
  .fields {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
  .target {
    background: var(--soft);
    padding: 12px;
    border-radius: 10px;
  }
  .target label:first-child,
  .fields label:last-child {
    grid-column: 1/-1;
  }
  .fields {
    display: flex;
    flex-direction: column;
  }
}
</style>
