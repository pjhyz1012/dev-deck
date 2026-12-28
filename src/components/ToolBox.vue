<script setup lang="ts">
import { reactive, ref, computed } from 'vue'
import { Copy, ArrowLeftRight, Star, X, Trash2, Play } from '@lucide/vue'
import { catalog, toolIds } from '../catalog'
import { modes, transform, type ToolId } from '../transforms'
defineProps<{ pins: string[] }>()
const emit = defineEmits<{ toggle: [id: string]; recent: [id: string]; message: [msg: string] }>()
function blank() {
  return { input: '', output: '', mode: 0, error: '', busy: false }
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
    state.output = await transform(active.value, state.input, state.mode)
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
  if (['url', 'unicode', 'base64', 'json', 'xml'].includes(active.value!)) state.mode = 1 - state.mode
}
const output = ref<HTMLTextAreaElement>()
async function copy() {
  try {
    await navigator.clipboard.writeText(current.value!.output)
    emit('message', '结果已复制')
  } catch {
    output.value?.select()
    emit('message', document.execCommand('copy') ? '结果已复制' : '已选中结果，请手动复制')
  }
}
function now() {
  if (!current.value) return
  current.value.input = current.value.mode ? new Date().toLocaleString('sv-SE') : String(Date.now())
  run()
}
</script>
<template>
  <section class="stack">
    <div class="tabs">
      <button :class="{ selected: !active }" @click="open()">全部工具</button>
      <div class="row" v-for="id in tabs.keys()" :key="id" :class="{ selected: active === id }">
        <button @click="open(id)">{{ catalog[id].name }}</button>
        <button class="icon" :aria-label="'关闭' + catalog[id].name" @click="close(id)"><X /></button>
      </div>
    </div>
    <article class="panel stack" v-if="active && current">
      <header>
        <h2>{{ catalog[active].name }}</h2>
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
        <i /><button class="plain" @click="Object.assign(current, blank())" :disabled="current.busy">
          <Trash2 />清空
        </button>
      </div>
      <div class="editors">
        <label
          >输入<textarea
            aria-label="输入"
            spellcheck="false"
            v-model="current.input"
            :placeholder="
              active === 'time' && current.mode ? '例如 2026-01-01 08:00:00' : catalog[active].hint
            "
            @keydown.ctrl.enter.prevent="run"
            @keydown.meta.enter.prevent="run"
          />
        </label>
        <label
          >输出<textarea
            aria-label="输出"
            spellcheck="false"
            ref="output"
            readonly
            :value="current.error || current.output"
            :class="{ red: current.error }"
            placeholder="处理结果"
          />
        </label>
      </div>
      <footer>
        <p>仅在本页处理，刷新即清空。Ctrl / ⌘ + Enter 执行</p>
        <i /><button
          v-if="active !== 'uuid' && active !== 'time'"
          :disabled="!current.output"
          @click="swap"
        >
          <ArrowLeftRight />结果作输入</button
        ><button :disabled="!current.output" @click="copy"><Copy />复制结果</button>
      </footer>
    </article>
    <div v-else class="directory">
      <article class="panel row" v-for="id in toolIds" :key="id">
        <button class="plain grow" @click="open(id)">
          <span class="tile" :style="{ '--tone': catalog[id].color }"
            ><component :is="catalog[id].icon" /></span
          >{{ catalog[id].name }}
        </button>
        <button class="icon" :aria-label="'切换常用 ' + catalog[id].name" @click="emit('toggle', id)">
          <Star :class="{ gold: pins.includes(id) }" />
        </button>
      </article>
    </div>
  </section>
</template>
