<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import {
  Clock3,
  FileText,
  CalendarRange,
  Download,
  Sparkles,
  RefreshCw,
  Save,
  History,
} from '@lucide/vue'
import { api } from '../api'
import type { Development } from '../development'

type Settings = {
  revision: number
  daily: boolean
  weekdays: boolean
  dailyTime: string
  weekly: boolean
  weekday: number
  weeklyTime: string
  project: string
  inbox: boolean
}
type Entry = { id: string; title: string; body: string; at: number; automatic: boolean }
type View = { settings: Settings; entries: Entry[]; failed: boolean }
const props = defineProps<{ dev: Development; target: string; saving: boolean }>()
const emit = defineEmits<{ ask: [body: string]; message: [text: string] }>()
const settings = ref<Settings>()
const entries = ref<Entry[]>([])
const selected = ref<Entry>()
const failed = ref(false)
const text = ref('')
const busy = ref('')
const error = ref('')
const project = ref(props.dev.selected)
const changed = computed(() => !!selected.value && text.value !== selected.value.body)
const dirty = ref(false)
const weekdays = ['周一', '周二', '周三', '周四', '周五', '周六', '周日']
const clock = (at: number) =>
  new Date(at).toLocaleString('zh-CN', {
    timeZone: 'Asia/Shanghai',
    month: 'numeric',
    day: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
    hour12: false,
  })
function select(item?: Entry) {
  selected.value = item
  text.value = item?.body || ''
}
function discard() {
  return !changed.value || confirm('放弃本页对报告的临时编辑？')
}
async function run(label: string, action: () => Promise<void>) {
  if (busy.value) return
  busy.value = label
  error.value = ''
  try {
    await action()
  } catch (e) {
    error.value = (e as Error).message
  } finally {
    busy.value = ''
  }
}
function load(target = '') {
  if (!discard() || (dirty.value && !confirm('放弃尚未保存的定时设置？'))) return
  run('加载', async () => {
    const data = await api<View>('reports')
    entries.value = data.entries
    failed.value = data.failed
    settings.value = data.settings
    dirty.value = false
    const item = target ? data.entries.find((e) => e.id === target) : data.entries[0]
    if (target && !item) error.value = '该报告已不在最近 30 份记录中。'
    select(item)
  })
}
function save() {
  run('保存', async () => {
    settings.value = await api<Settings>('reports/settings', 'PUT', settings.value)
    dirty.value = false
    emit('message', '已保存定时设置')
  })
}
function generate(kind: string) {
  if (!discard()) return
  run(kind, async () => {
    const item = await api<Entry>('reports', 'POST', { kind, project: project.value }, 55000)
    entries.value = [item, ...entries.value].slice(0, 30)
    select(item)
  })
}
function download() {
  if (!selected.value) return
  const link = document.createElement('a')
  link.href = URL.createObjectURL(new Blob([text.value], { type: 'text/plain;charset=utf-8' }))
  link.download = 'DevDeck-' + selected.value.title + '.txt'
  link.click()
  setTimeout(() => URL.revokeObjectURL(link.href), 1000)
}
onMounted(() => load(props.target))
</script>
<template>
  <section class="stack reports">
    <header class="wrap">
      <h2><FileText />工作报告</h2>
      <button :disabled="!!busy" @click="load()"><RefreshCw />刷新记录</button>
    </header>
    <p v-if="error" role="alert" class="red">{{ error }}</p>
    <p v-if="failed" class="red">上次定时任务未完成，请检查配置和数据库。</p>
    <div class="report-grid">
      <div class="stack">
        <article class="panel">
          <label
            >附加团队动态<select aria-label="报告项目" v-model="project" :disabled="!!busy">
              <option value="">仅个人工作台</option>
              <option v-for="p in dev.list" :key="p.id" :value="p.id">{{ p.name }}</option>
            </select></label
          >
          <div class="row wrap">
            <button class="primary" :disabled="!!busy || saving" @click="generate('daily')">
              <FileText />{{ busy === 'daily' ? '正在汇总…' : '生成日报' }}
            </button>
            <button :disabled="!!busy || saving" @click="generate('weekly')">
              <CalendarRange />{{ busy === 'weekly' ? '正在汇总…' : '生成周报' }}
            </button>
          </div>
          <small
            >汇总今天或本周一至今的记录。所选项目仅统计最近 15 条提交和 20 次构建中的期间数据。</small
          >
          <template v-if="selected">
            <hr />
            <header class="wrap">
              <b>{{ selected.title }}</b
              ><small
                >{{ selected.automatic ? '定时生成' : '手动生成' }} · {{ clock(selected.at) }}</small
              >
            </header>
            <textarea aria-label="报告正文" rows="16" :disabled="!!busy" v-model="text" />
            <div class="row wrap">
              <button :disabled="!text.trim() || !!busy" @click="download"><Download />下载文本</button>
              <button :disabled="!text.trim() || !!busy" @click="emit('ask', text)">
                <Sparkles />AI 润色
              </button>
              <button class="plain" v-if="changed" @click="select(selected)">还原原文</button>
            </div>
            <small>原始报告已留存。编辑仅在本页有效，离开前请下载。AI 润色需预览并确认发送。</small>
          </template>
          <div v-else class="placeholder">
            <FileText /><b>{{ busy ? '正在读取…' : '暂无选中的报告' }}</b
            ><small>可直接生成，无需配置模型。</small>
          </div>
        </article>
      </div>
      <div class="stack">
        <form v-if="settings" class="panel schedule" @submit.prevent="save" @input="dirty = true">
          <h2><Clock3 />定时生成</h2>
          <fieldset :disabled="!!busy">
            <label
              >定时报告项目<select v-model="settings.project">
                <option value="">仅个人工作台</option>
                <option
                  v-if="settings.project && !dev.list.some((p) => p.id === settings?.project)"
                  :value="settings.project"
                  disabled
                >
                  原项目不可用
                </option>
                <option v-for="p in dev.list" :key="p.id" :value="p.id">{{ p.name }}</option>
              </select></label
            >
            <div class="row wrap">
              <label class="check"><input type="checkbox" v-model="settings.daily" />日报</label><i />
              <input type="time" aria-label="日报时间" required v-model="settings.dailyTime" />
            </div>
            <label v-if="settings.daily" class="check"
              ><input type="checkbox" v-model="settings.weekdays" />仅周一至周五</label
            >
            <div class="row wrap">
              <label class="check"><input type="checkbox" v-model="settings.weekly" />周报</label><i />
              <select aria-label="周报星期" v-model="settings.weekday">
                <option v-for="(name, i) in weekdays" :key="name" :value="i + 1">{{ name }}</option>
              </select>
              <input type="time" aria-label="周报时间" required v-model="settings.weeklyTime" />
            </div>
            <label class="check"
              ><input type="checkbox" v-model="settings.inbox" />生成后发送站内提醒</label
            >
            <small
              >使用北京时间。当天已到设定时间，启用后会在下一次检查生成。不会自动调用 AI
              或向群聊推送。</small
            >
            <button type="submit"><Save />保存定时设置</button>
          </fieldset>
        </form>
        <article class="panel history">
          <h2>
            <History />最近报告 <em>{{ entries.length }} / 30</em>
          </h2>
          <p v-if="!entries.length">生成的原始报告会保存在这里。</p>
          <button
            v-for="e in entries"
            :key="e.id"
            :class="{ selected: selected?.id === e.id }"
            :disabled="!!busy"
            @click="discard() && select(e)"
          >
            {{ e.title }}<small>{{ e.automatic ? '自动' : '手动' }} · {{ clock(e.at) }}</small>
          </button>
        </article>
      </div>
    </div>
  </section>
</template>
<style scoped>
.report-grid {
  display: grid;
  grid-template-columns: minmax(0, 1.8fr) minmax(315px, 1fr);
  gap: var(--gap);
  align-items: start;
}
.report-grid > .stack {
  min-width: 0;
}
.schedule fieldset {
  display: grid;
  gap: 12px;
  border: 0;
  padding: 0;
  margin: 0;
  min-width: 0;
}
.schedule fieldset input[type='time'],
.schedule fieldset select {
  padding: 8px 6px;
}
.schedule .row {
  gap: 5px;
}
.placeholder {
  padding: 56px 0;
  display: grid;
  justify-items: center;
  gap: 14px;
  background: var(--soft);
  border-radius: 12px;
  color: var(--text);
}
.placeholder svg {
  width: 36px;
  height: 36px;
  color: var(--blue);
}
.history {
  gap: 8px;
  max-height: 520px;
  overflow: auto;
}
.history h2 {
  margin-bottom: 8px;
}
.history button {
  padding: 10px 12px;
  text-align: left;
  align-items: start;
  flex-direction: column;
  gap: 4px;
  min-height: fit-content;
  line-height: 1.6;
}
textarea {
  width: 100%;
}
@media (max-width: 1080px) {
  .report-grid {
    grid-template-columns: minmax(0, 1fr);
  }
}
@media (max-width: 420px) {
  .reports .panel {
    padding: 14px;
  }
  .reports button {
    font-size: 13px;
    padding-inline: 9px;
  }
}
</style>
