<script setup lang="ts">
import { computed, nextTick, onMounted, onUnmounted, ref, useId, watch } from 'vue'
import { Check, ChevronDown, Plus, Search } from '@lucide/vue'

const props = defineProps<{ groups: string[] }>()
const selected = defineModel<string>({ required: true })
const root = ref<HTMLElement>()
const trigger = ref<HTMLButtonElement>()
const input = ref<HTMLInputElement>()
const list = ref<HTMLElement>()
const id = useId()
const open = ref(false)
const creating = ref(false)
const query = ref('')
const index = ref(0)
const name = computed(() => query.value.trim())
const choices = computed(() => [...new Set([...props.groups, selected.value].filter(Boolean))])
const matches = computed(() =>
  choices.value.filter((g) => g.toLowerCase().includes(name.value.toLowerCase())),
)
const existing = computed(() => matches.value.find((g) => g.toLowerCase() === name.value.toLowerCase()))
watch(query, () => {
  index.value = 0
  if (list.value) list.value.scrollTop = 0
})
function show() {
  query.value = ''
  creating.value = false
  open.value = true
  index.value = 0
  nextTick(() => input.value?.focus())
}
function close() {
  open.value = false
  trigger.value?.focus({ preventScroll: true })
}
function outside(e: Event) {
  if (open.value && !root.value?.contains(e.target as Node)) open.value = false
}
onMounted(() => {
  document.addEventListener('pointerdown', outside, true)
  document.addEventListener('focusin', outside, true)
})
onUnmounted(() => {
  document.removeEventListener('pointerdown', outside, true)
  document.removeEventListener('focusin', outside, true)
})
function choose(group: string) {
  selected.value = group
  close()
}
function create() {
  if (name.value) choose(existing.value || name.value)
  else {
    creating.value = true
    nextTick(() => input.value?.focus())
  }
}
function keyboard(e: KeyboardEvent) {
  if (e.isComposing) return
  if (e.key === 'Escape' && open.value) {
    e.preventDefault()
    e.stopPropagation()
    close()
  } else if (e.target === input.value) {
    if (e.key === 'Enter') {
      e.preventDefault()
      if (!creating.value && matches.value.length) choose(matches.value[index.value])
      else if (name.value) create()
    } else if (!creating.value && matches.value.length && ['ArrowUp', 'ArrowDown'].includes(e.key)) {
      e.preventDefault()
      const n = matches.value.length
      index.value = (index.value + (e.key === 'ArrowDown' ? 1 : -1) + n) % n
      list.value?.children[index.value]?.scrollIntoView({ block: 'nearest' })
    }
  }
}
</script>

<template>
  <div class="group-select" ref="root" @keydown="keyboard">
    <span :id="id + '-label'">分组</span>
    <button
      type="button"
      class="trigger"
      ref="trigger"
      :aria-labelledby="id + '-label'"
      :aria-expanded="open"
      :aria-controls="open ? id : undefined"
      aria-haspopup="listbox"
      @click="open ? close() : show()"
      @keydown.down.prevent="show"
    >
      <span :class="{ placeholder: !selected }">{{ selected || '请选择分组' }}</span><ChevronDown />
    </button>
    <div v-if="open" class="picker">
      <div class="group-search">
        <Search v-if="!creating" />
        <input
          ref="input"
          v-model="query"
          maxlength="24"
          autocomplete="off"
          :aria-label="creating ? '新分组名称' : '搜索分组'"
          :placeholder="creating ? '输入新分组名称' : '搜索分组'"
          :role="creating ? 'textbox' : 'combobox'"
          :aria-expanded="creating ? undefined : true"
          :aria-controls="creating ? undefined : id"
          :aria-activedescendant="!creating && matches.length ? id + '-' + index : undefined"
        />
      </div>
      <template v-if="!creating">
        <div role="listbox" aria-label="已有分组" :id="id" class="options" ref="list">
          <button
            type="button"
            role="option"
            v-for="(group, i) in matches"
            :key="group"
            :id="id + '-' + i"
            :aria-selected="selected === group"
            :class="{ active: i === index }"
            tabindex="-1"
            @mousemove="index = i"
            @click="choose(group)"
          >
            <span>{{ group }}</span><Check v-if="selected === group" />
          </button>
        </div>
        <p v-if="!matches.length" role="status">{{ choices.length ? '没有匹配的分组' : '暂无分组' }}</p>
        <button type="button" class="new" v-if="!existing" @click="create">
          <Plus /><span>新建分组{{ name ? '「' + name + '」' : '' }}</span>
        </button>
      </template>
      <div class="row" v-else>
        <button type="button" class="grow" @click="show">返回</button>
        <button type="button" class="primary grow" :disabled="!name" @click="create">
          {{ existing ? '使用已有分组' : '确定' }}
        </button>
      </div>
    </div>
  </div>
</template>

<style scoped>
.group-select {
  position: relative;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 8px;
  color: var(--text);
}
.trigger {
  justify-content: space-between;
  text-align: left;
  min-height: 40px;
  padding: 8px 12px;
  background: var(--soft);
  font-weight: 400;
}
.trigger svg,
.group-search svg {
  width: 16px;
  height: 16px;
  color: var(--muted);
}
.trigger[aria-expanded='true'] {
  border-color: var(--blue);
  box-shadow: 0 0 0 3px color-mix(in srgb, var(--blue) 12%, transparent);
}
.trigger[aria-expanded='true'] svg {
  transform: rotate(180deg);
  color: var(--blue);
}
.placeholder {
  color: var(--muted);
}
.picker {
  position: absolute;
  top: calc(100% + 5px);
  right: 0;
  z-index: 3;
  width: max(100%, min(252px, calc(94vw - 48px)));
  background: var(--paper);
  border: 1px solid var(--line);
  border-radius: 12px;
  padding: 6px;
  box-shadow:
    0 4px 10px #0b1c3210,
    0 14px 36px #0b1c3226;
}
.group-search {
  position: relative;
  margin: 3px 3px 8px;
}
.group-search svg {
  position: absolute;
  top: 50%;
  left: 10px;
  transform: translateY(-50%);
  pointer-events: none;
}
.group-search input:not([type='checkbox']) {
  width: 100%;
  padding-block: 8px;
}
.group-search svg + input:not([type='checkbox']) {
  padding-left: 32px;
}
.options {
  max-height: min(192px, 26dvh);
  overflow: auto;
  overscroll-behavior: contain;
  scrollbar-width: thin;
  scrollbar-color: var(--muted) transparent;
}
.options button,
.new {
  justify-content: space-between;
  text-align: left;
  width: 100%;
  padding: 8px 10px;
  min-height: 37px;
  border: 0;
  font-weight: 400;
  line-height: 1.45;
}
.group-select button span {
  min-width: 0;
  overflow-wrap: anywhere;
}
.options button[aria-selected='true'] {
  font-weight: 600;
  color: var(--blue);
  background: var(--tint);
}
.options button.active {
  background: color-mix(in srgb, var(--blue) 12%, var(--paper));
  color: var(--blue);
}
.picker .new {
  justify-content: flex-start;
  color: var(--blue);
  font-weight: 600;
  margin-top: 5px;
  gap: 6px;
}
.picker p {
  color: var(--muted);
  padding: 10px;
  font-size: 13px;
  text-align: center;
}
</style>
