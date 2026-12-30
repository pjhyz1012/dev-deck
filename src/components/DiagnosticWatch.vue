<script setup lang="ts">
import { ref, computed, onMounted } from 'vue'
import { Bell, Settings2 } from '@lucide/vue'
import { api, ApiError } from '../api'
import type { Project } from '../development'
import Modal from './Modal.vue'
const props = defineProps<{ projects: Project[]; selected: string; ready: boolean }>()
type Watch = { projectId: string; id: string; unstable: boolean; path: string }
type Settings = { connection: string; interval: number; watches: Watch[] }
const settings = ref<Settings>(),
  editing = ref(false),
  busy = ref(false),
  error = ref(''),
  projectId = ref(''),
  mode = ref('off')
const project = computed(() => props.projects.find((p) => p.id === projectId.value))
const current = computed(() => settings.value?.watches.find((w) => w.projectId === projectId.value))
const total = computed(() => settings.value?.watches.length || 0)
function choose(id: string) {
  projectId.value = id
  mode.value = current.value ? (current.value.unstable ? 'all' : 'failed') : 'off'
}
async function load() {
  busy.value = true
  error.value = ''
  try {
    settings.value = await api('diagnostics/automation')
    choose(
      props.projects.some((p) => p.id === props.selected) ? props.selected : props.projects[0]?.id || '',
    )
  } catch (e) {
    error.value = (e as Error).message
  } finally {
    busy.value = false
  }
}
function edit() {
  editing.value = true
  void load()
}
async function save() {
  const p = project.value
  if (!settings.value || !p || busy.value) return
  busy.value = true
  error.value = ''
  try {
    settings.value = await api('diagnostics/automation', 'PUT', {
      projectId: p.id,
      revision: p.revision,
      connection: settings.value.connection,
      id: current.value?.id ?? null,
      enabled: mode.value !== 'off',
      unstable: mode.value === 'all',
    })
    editing.value = false
  } catch (e) {
    error.value =
      e instanceof ApiError && e.status === 409
        ? '项目或连接已变化，请刷新工作台再设置。'
        : (e as Error).message
  } finally {
    busy.value = false
  }
}
onMounted(load)
</script>
<template>
  <button aria-label="自动诊断" :disabled="busy" @click="edit">
    <Bell v-if="total" /><Settings2 v-else />自动诊断<em v-if="total">{{ total }}</em>
  </button>
  <Modal v-if="editing" title="自动诊断" @close="!busy && (editing = false)">
    <template v-if="settings">
      <p>
        按项目开启。只在工作台内读取 Jenkins 日志并生成报告，不调用模型或重新构建。结果可在消息中心查看。
      </p>
      <small v-if="settings.interval"
        >随消息中心每 {{ settings.interval }} 秒检查一次，每次查看各任务最近 20 次构建。</small
      >
      <p v-else class="red">
        定时检查已关闭。可通过「消息中心 → 立即检查」执行，启用定时检查需将 NOTIFY_INTERVAL_SECONDS
        设为正数。
      </p>
      <template v-if="projects.length">
        <label
          >诊断项目<select
            :value="projectId"
            :disabled="busy"
            @change="choose(($event.target as HTMLSelectElement).value)"
          >
            <option v-for="p in projects" :key="p.id" :value="p.id">
              {{ p.name }} · {{ p.jobPath }}
            </option>
          </select></label
        >
        <label
          >触发条件<select aria-label="触发条件" v-model="mode" :disabled="busy">
            <option value="off">关闭</option>
            <option value="failed" :disabled="!ready">构建失败</option>
            <option value="all" :disabled="!ready">构建失败或不稳定</option>
          </select></label
        >
        <small>开启时跳过已结束的构建。更换 Jenkins 连接或任务路径后需重新开启。</small>
        <small v-if="total"
          >已开启 ·
          {{
            projects
              .filter((p) => settings?.watches.some((w) => w.projectId === p.id))
              .map((p) => p.name)
              .join('、')
          }}</small
        >
      </template>
      <p v-else>请先在开发中心为项目关联 Jenkins 任务。</p>
      <p v-if="!ready">请先在「Jenkins 构建」配置连接。</p>
    </template>
    <p class="red" v-if="error" role="alert">{{ error }}</p>
    <footer>
      <button :disabled="busy" @click="editing = false">取消</button>
      <button v-if="!settings" :disabled="busy" @click="load">重新读取</button>
      <button
        class="primary"
        v-else
        :disabled="busy || !project || (!current && mode === 'off') || (!ready && mode !== 'off')"
        @click="save"
      >
        {{ busy ? '处理中…' : '保存自动诊断' }}
      </button>
    </footer>
  </Modal>
</template>
