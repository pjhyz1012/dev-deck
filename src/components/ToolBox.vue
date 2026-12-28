<script setup lang="ts">
import { reactive, ref, computed, defineAsyncComponent } from 'vue'
import {
  Copy,
  ArrowLeftRight,
  Star,
  X,
  Trash2,
  Play,
  WrapText,
  GripVertical,
  ChevronsDownUp,
  ChevronsUpDown,
  Search,
} from '@lucide/vue'
import { catalog, toolIds } from '../catalog'
import { modes, transform, type ToolId } from '../transforms'
const CodePane = defineAsyncComponent(() => import('./CodePane.vue'))
defineProps<{ pins: string[]; dark: boolean }>()
const split = ref(50)
const wrap = ref(true)
const stage = ref<HTMLElement>()
const query = ref('')
const choices = computed(() =>
  toolIds.filter((id) =>
    (id + catalog[id].name + catalog[id].hint).toLowerCase().includes(query.value.trim().toLowerCase()),
  ),
)
const inputPane = ref<InstanceType<typeof CodePane>>()
const outputPane = ref<InstanceType<typeof CodePane>>()
function resize(value: number) {
  split.value = Math.max(24, Math.min(76, Math.round(value)))
}
function drag(e: PointerEvent) {
  if (!(e.currentTarget as HTMLElement).hasPointerCapture(e.pointerId) || !stage.value) return
  const rect = stage.value.getBoundingClientRect()
  resize(((e.clientX - rect.left) / rect.width) * 100)
}
function fold(value: boolean) {
  inputPane.value?.fold(value)
  outputPane.value?.fold(value)
}

const emit = defineEmits<{ toggle: [id: string]; recent: [id: string]; message: [msg: string] }>()
function blank() {
  return { input: '', other: '', output: '', mode: 0, error: '', busy: false }
}
const tabs = reactive(new Map<ToolId, ReturnType<typeof blank>>())
const active = ref<ToolId>()
const current = computed(() => active.value && tabs.get(active.value))
function open(id?: ToolId, value?: string) {
  if (id) {
    if (!tabs.has(id)) tabs.set(id, blank())
    emit('recent', id)
  }
  active.value = id
  if (id === 'time' && value && current.value) {
    current.value.input = value
    current.value.mode = 0
    run()
  }
}
defineExpose({ open })
function close(id: ToolId) {
  tabs.delete(id)
  if (active.value === id) active.value = Array.from(tabs.keys()).pop()
}
async function run() {
  const state = current.value
  if (!state || !active.value || state.busy) return
  state.error = state.output = ''
  state.busy = true
  try {
    state.output = await transform(active.value, state.input, state.mode, state.other)
  } catch (e) {
    state.error = e instanceof Error ? e.message : '转换失败，请检查输入'
  } finally {
    state.busy = false
  }
}
function swap() {
  const state = current.value!
  state.input = state.output
  state.output = ''
  if (['url', 'unicode', 'base64', 'json', 'xml', 'hex', 'html', 'query'].includes(active.value!))
    state.mode = 1 - state.mode
}

async function copy() {
  try {
    await navigator.clipboard.writeText(current.value!.output)
    emit('message', '结果已复制')
  } catch {
    emit('message', outputPane.value?.copySelected() ? '结果已复制' : '请选中输出内容并手动复制')
  }
}
function now() {
  if (!current.value) return
  current.value.input = current.value.mode ? new Date().toLocaleString('sv-SE') : String(Date.now())
  run()
}
</script>
<template>
  <section class="stack toolbox">
    <div class="tabs" v-if="tabs.size">
      <button :class="{ selected: !active }" @click="open()">全部工具</button>
      <div class="row" v-for="id in tabs.keys()" :key="id" :class="{ selected: active === id }">
        <button @click="open(id)">{{ catalog[id].name }}</button>
        <button class="icon" :aria-label="'关闭' + catalog[id].name" @click="close(id)"><X /></button>
      </div>
    </div>
    <article class="panel stack bench" v-if="active && current">
      <header>
        <h2><component :is="catalog[active].icon" />{{ catalog[active].name }}</h2>
        <button @click="emit('toggle', active)">
          <Star :class="{ gold: pins.includes(active) }" />{{
            pins.includes(active) ? '取消常用' : '设为常用'
          }}
        </button>
      </header>
      <div class="row wrap">
        <select aria-label="操作" v-model="current.mode" @change="current.output = current.error = ''">
          <option v-for="(name, index) in modes[active]" :key="name" :value="index">{{ name }}</option>
        </select>
        <button v-if="active === 'time'" @click="now">当前时间</button>
        <button class="primary" :disabled="current.busy" @click="run">
          <Play />{{ active === 'sql' ? '格式化' : modes[active][current.mode] }}
        </button>
        <i />
        <button
          class="icon"
          aria-label="自动换行"
          title="自动换行"
          :aria-pressed="wrap"
          :class="{ selected: wrap }"
          @click="wrap = !wrap"
        >
          <WrapText />
        </button>
        <template v-if="['json', 'sql', 'xml'].includes(active)">
          <button class="icon" title="折叠全部" aria-label="折叠全部" @click="fold(true)">
            <ChevronsDownUp />
          </button>
          <button class="icon" title="展开全部" aria-label="展开全部" @click="fold(false)">
            <ChevronsUpDown />
          </button>
        </template>
        <button class="plain" @click="Object.assign(current, blank())" :disabled="current.busy">
          <Trash2 />清空
        </button>
      </div>
      <div class="split" ref="stage" :style="{ '--ratio': split + '%' }" :key="active">
        <div class="source">
          <header>
            输入<small>{{ current.input.length }} 字符</small>
          </header>
          <CodePane
            ref="inputPane"
            :text="current.input"
            :tool="active"
            :mode="current.mode"
            :dark="dark"
            :wrap="wrap"
            :hint="active === 'time' && current.mode ? '例如 2026-01-01 08:00:00' : catalog[active].hint"
            @update="current.input = $event"
            @run="run"
          />
        </div>
        <div
          class="divider"
          role="separator"
          tabindex="0"
          aria-orientation="vertical"
          aria-label="调整输入区宽度"
          :aria-valuenow="split"
          aria-valuemin="24"
          aria-valuemax="76"
          @pointerdown="($event.currentTarget as HTMLElement).setPointerCapture($event.pointerId)"
          @pointermove="drag"
          @dblclick="resize(50)"
          @keydown.left.prevent="resize(split - 5)"
          @keydown.right.prevent="resize(split + 5)"
          @keydown.enter="resize(50)"
          title="拖动分栏，双击还原"
        >
          <GripVertical />
        </div>
        <div class="source">
          <template v-if="active === 'diff'">
            <header>
              对照内容<small>{{ current.other.length }} 字符</small>
            </header>
            <CodePane
              label="对照内容"
              :text="current.other"
              :tool="active"
              :mode="current.mode"
              :dark="dark"
              :wrap="wrap"
              hint="输入待对比内容"
              @update="current.other = $event"
              @run="run"
            />
          </template>
          <template v-else>
            <header>
              输出<small>{{ current.error ? '处理失败' : current.output.length + ' 字符' }}</small>
            </header>
            <CodePane
              ref="outputPane"
              :text="current.error || current.output"
              readonly
              :error="!!current.error"
              :tool="active"
              :mode="current.mode"
              :dark="dark"
              :wrap="wrap"
              hint="处理结果"
            />
          </template>
        </div>
      </div>
      <pre
        v-if="active === 'diff' && (current.error || current.output)"
        class="comparison"
        :class="{ red: current.error }"
        >{{ current.error || current.output }}</pre>
      <footer>
        <p>仅在本页处理，刷新即清空。Ctrl / ⌘ + Enter 执行</p>
        <i /><button
          v-if="active !== 'diff' && active !== 'uuid' && active !== 'time'"
          :disabled="!current.output"
          @click="swap"
        >
          <ArrowLeftRight />结果作输入</button
        ><button :disabled="!current.output" @click="copy"><Copy />复制结果</button>
      </footer>
    </article>
    <template v-else>
      <header class="wrap">
        <h2>
          工具箱 <em>{{ choices.length }}</em>
        </h2>
        <label class="row tool-search"
          ><Search /><input
            type="search"
            aria-label="搜索开发工具"
            placeholder="搜索开发工具"
            v-model="query"
        /></label>
      </header>
      <p v-if="!choices.length" class="empty">没有匹配的工具</p>
      <div class="directory">
        <article class="panel row" v-for="id in choices" :key="id">
          <button class="plain grow" :aria-label="catalog[id].name" @click="open(id)">
            <span class="tile" :style="{ '--tone': catalog[id].color }"
              ><component :is="catalog[id].icon" /></span
            ><span
              >{{ catalog[id].name }}<small>{{ modes[id].join(' · ') }}</small></span
            >
          </button>
          <button class="icon" :aria-label="'切换常用 ' + catalog[id].name" @click="emit('toggle', id)">
            <Star :class="{ gold: pins.includes(id) }" />
          </button>
        </article>
      </div>
    </template>
  </section>
</template>
<style scoped>
.comparison {
  max-height: 34vh;
  overflow: auto;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  padding: 15px;
  background: var(--soft);
  border-radius: 10px;
  margin: 0;
  line-height: 1.8;
}
.toolbox {
  gap: 14px;
}
.bench {
  gap: 14px;
}
.tool-search {
  flex-direction: row;
  gap: 7px;
  color: var(--muted);
}
.tool-search input {
  background: var(--paper);
  width: min(240px, 70vw);
}
.split {
  display: grid;
  grid-template-columns: calc(var(--ratio) - 8px) 16px minmax(0, 1fr);
  align-items: stretch;
}
.divider {
  touch-action: none;
  cursor: col-resize;
  display: grid;
  place-items: center;
  color: var(--muted);
}
.divider:hover,
.divider:focus-visible {
  color: var(--blue);
  background: var(--tint);
}
.divider svg {
  width: 16px;
}
.source {
  min-width: 0;
  overflow: hidden;
  border: 1px solid var(--line);
  border-radius: 10px;
}
.source:focus-within {
  border-color: var(--blue);
}
.source header {
  background: var(--soft);
  border-bottom: 1px solid var(--line);
  padding: 8px 14px;
  color: var(--text);
  font-size: 13px;
}
@media (max-width: 725px) {
  .split {
    grid-template-columns: minmax(0, 1fr);
    gap: 12px;
  }
  .divider {
    display: none;
  }
  .bench {
    padding: 12px;
  }
  .bench button {
    font-size: 12px;
  }
  .bench header {
    flex-wrap: wrap;
  }
  .bench h2 {
    font-size: 15px;
  }
  .bench .row {
    gap: 5px;
  }
  .bench .row select {
    max-width: 125px;
  }
}
</style>
