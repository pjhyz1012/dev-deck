<script setup lang="ts">
import { ref } from 'vue'
import { Sparkles, ArrowUpRight, Plus, Check, Stethoscope, SquareCheckBig, Terminal } from '@lucide/vue'
import { toggleTask, type Task } from '../model'
import type { Session } from '../assistant'
import AiPanel from './AiPanel.vue'
import type { Build, Development } from '../development'
import { serverMode } from '../api'
import Modal from './Modal.vue'
defineProps<{ dev: Development; tasks: Task[]; context: string; ai: Session }>()
const emit = defineEmits<{
  close: []
  task: [text: string]
  note: [text: string]
  record: [text: string]
  release: [text: string]
  diagnose: [build: Build]
  projects: []
  search: []
}>()
const draft = ref('')
function add() {
  if (!draft.value.trim()) return
  emit('task', draft.value.trim())
  draft.value = ''
}
</script>
<template>
  <Modal class="assistant" title="工作助手" @close="emit('close')">
    <div v-if="serverMode" class="switches chooser">
      <button :class="{ selected: !ai.active }" @click="ai.active = false">工作概览</button>
      <button :class="{ selected: ai.active }" @click="ai.active = true"><Sparkles />AI 助手</button>
    </div>
    <AiPanel
      v-if="serverMode && ai.active"
      :session="ai"
      :tasks="tasks"
      :dev="dev"
      @release="emit('release', $event)"
      @record="emit('record', $event)"
      @note="emit('note', $event)"
    />
    <template v-else>
      <div class="summary">
        <Sparkles /><span>{{ context }} · 任务概览</span
        ><strong>还有 {{ tasks.filter((t) => !t.done).length }} 项待办</strong>
      </div>
      <section v-if="serverMode" class="stack">
        <header>
          <h2><Stethoscope />构建排查</h2>
          <button class="plain more" @click="emit('projects')">开发中心<ArrowUpRight /></button>
        </header>
        <p v-if="dev.loading || dev.busy.builds">正在获取构建…</p>
        <p v-else-if="dev.reason('builds')">{{ dev.reason('builds') }}</p>
        <p v-else-if="!dev.project">请在开发中心添加项目。</p>
        <template v-else>
          <p>
            {{ dev.project.name }} ·
            {{
              dev.streams.builds.length
                ? '近 ' + dev.streams.builds.length + ' 次构建有 ' + dev.alerts.length + ' 次异常'
                : '暂无构建'
            }}
          </p>
          <button
            class="problem"
            v-for="b in dev.alerts.slice(0, 5)"
            :key="b.number"
            @click="emit('diagnose', b)"
          >
            <b>#{{ b.number }}</b
            ><span class="red">{{ b.result === 'FAILURE' ? '失败' : '不稳定' }}</span
            ><i />
            {{
              b.taskId
                ? '查看报告'
                : dev.connections.agent && dev.project.agentJob
                  ? 'DevAgent 诊断'
                  : '查看日志'
            }}<ArrowUpRight />
          </button>
        </template>
      </section>
      <hr />
      <section class="stack">
        <h2><SquareCheckBig />快速处理</h2>
        <button
          v-for="t in tasks.filter((t) => !t.done).slice(0, 5)"
          :key="t.id"
          class="plain grow finish"
          @click="toggleTask(t)"
        >
          {{ t.title }}<i /><Check />
        </button>
        <form class="row" @submit.prevent="add">
          <input
            class="grow"
            v-model="draft"
            maxlength="160"
            placeholder="新建待办"
            aria-label="助手待办"
          />
          <button class="primary" aria-label="添加助手待办"><Plus /></button>
        </form>
      </section>
      <button @click="emit('search')"><Terminal />打开快捷命令<i /><kbd>Ctrl K</kbd></button>
    </template>
  </Modal>
</template>
<style scoped>
.assistant {
  margin: 0 0 0 auto;
  max-height: 100dvh;
  height: 100dvh;
  width: min(458px, 100%);
  max-width: 100%;
  border-radius: 16px 0 0 16px;
}
.chooser {
  width: 100%;
  flex-wrap: nowrap;
}
.chooser button {
  flex: 1;
  min-height: 34px;
  white-space: nowrap;
}
.summary {
  background: linear-gradient(110deg, var(--ice), var(--sky));
  color: var(--blue);
  border-radius: 12px;
  padding: 16px;
  font-size: 13px;
}
.summary svg {
  vertical-align: middle;
  margin-right: 6px;
}
.summary strong {
  display: block;
  margin-top: 9px;
  font-size: 20px;
  color: var(--fg);
}
.problem {
  color: var(--blue);
  font-size: 13px;
}
.problem b {
  color: var(--fg);
}
.assistant h2 {
  font-size: 15px;
}
.assistant .finish {
  padding: 0;
  min-height: 32px;
  font-size: 13px;
  flex: none;
}
.finish svg {
  color: var(--muted);
}
</style>
