<script setup lang="ts">
import { computed, ref } from 'vue'
import { ArrowUp, ArrowDown, GripVertical, Plus, X, Columns2, StretchHorizontal } from '@lucide/vue'
import { serverMode } from '../api'
import { catalog, toolIds } from '../catalog'
import {
  widgets,
  shortcuts,
  availableQuick,
  move,
  type Workspace,
  type Quick,
  type Widget,
} from '../model'
import { dashboard, order, presets, template, type Layout } from '../layout'
import Modal from './Modal.vue'
const props = defineProps<{ workspace: Workspace }>()
const emit = defineEmits<{ close: []; apply: [data: Layout & { pins: string[]; quick: Quick[] }] }>()
const w = props.workspace
const layout = ref<Layout>({
  layout: [...w.layout],
  hidden: [...w.hidden],
  hideActivity: !!w.hideActivity,
  activityAt: order(w, true).indexOf('activity'),
  wide: [...(w.wide || [])],
})
const quick = ref([...(w.quick || [])])
const pins = ref([...w.pins])
const tabs = ['首页布局', '快捷操作', '常用工具']
const tab = ref(0)
const dragging = ref('')
const hover = ref('')
const keys = computed(() => order(layout.value, serverMode))
const grid = computed(() => dashboard(layout.value, serverMode))
const options = (Object.keys(shortcuts) as Quick[]).filter((k) => availableQuick(k, serverMode))
const choices = computed(() =>
  tab.value === 1
    ? options.map((id) => ({ id, name: shortcuts[id] }))
    : toolIds.map((id) => ({ id, name: catalog[id].name })),
)
const selected = computed<string[]>(() => (tab.value === 1 ? quick.value : pins.value))
const names = computed(
  () =>
    new Map<string, string>(
      tab.value === 1 ? Object.entries(shortcuts) : toolIds.map((id) => [id, catalog[id].name]),
    ),
)
function toggle(list: string[], key: string) {
  const i = list.indexOf(key)
  if (i === -1) list.push(key)
  else list.splice(i, 1)
}
function reorder(from: number, to: number) {
  if (tab.value !== 0) return move(selected.value, from, to)
  const list = [...keys.value]
  move(list, from, to)
  layout.value.layout = list.filter((k) => k !== 'activity')
  if (serverMode) layout.value.activityAt = list.indexOf('activity')
}
function drop(key: string) {
  const list: string[] = tab.value === 0 ? keys.value : selected.value
  if (dragging.value) reorder(list.indexOf(dragging.value), list.indexOf(key))
  dragging.value = hover.value = ''
}
function choose(index: number) {
  layout.value = template(presets[index])
  quick.value = presets[index].quick.filter((k) => availableQuick(k, serverMode))
}
function visible(k: Widget) {
  return k === 'activity' ? !layout.value.hideActivity : !layout.value.hidden.includes(k)
}
function toggleCard(k: Widget) {
  if (k === 'activity') layout.value.hideActivity = !layout.value.hideActivity
  else toggle(layout.value.hidden, k)
}
</script>
<template>
  <Modal class="layout-window" title="自定义布局" @close="emit('close')">
    <div class="tabs">
      <button v-for="(label, i) in tabs" :key="label" :class="{ selected: tab === i }" @click="tab = i">
        {{ label }}
      </button>
    </div>
    <div class="layout-body">
      <template v-if="tab === 0">
        <div class="row wrap presets">
          <small>套用模板</small
          ><button v-for="(p, i) in presets" :key="p.name" @click="choose(i)">{{ p.name }}</button>
        </div>
        <small>模板会调整布局和快捷操作。拖动预览卡片或用箭头排序，单独一张卡片会自动铺满。</small>
        <div class="mini">
          <div
            v-for="{ key, full } in grid"
            :key="key"
            :class="{ full, over: hover === key }"
            :data-card="key"
            draggable="true"
            @dragstart="dragging = key"
            @dragenter.prevent="hover = key"
            @dragover.prevent
            @drop.prevent="drop(key)"
            @dragend="dragging = hover = ''"
          >
            <GripVertical />{{ widgets[key] }}
          </div>
        </div>
        <div class="lines">
          <div class="row" v-for="(key, i) in keys" :key="key">
            <label class="grow check"
              ><input
                type="checkbox"
                :checked="visible(key)"
                :disabled="
                  key !== 'activity' && visible(key) && layout.hidden.length === layout.layout.length - 1
                "
                @change="toggleCard(key)"
              />{{ widgets[key] }}</label
            >
            <button
              class="size"
              :aria-label="widgets[key] + '宽度'"
              :disabled="!visible(key)"
              :aria-pressed="layout.wide?.includes(key)"
              @click="toggle(layout.wide!, key)"
            >
              <template v-if="layout.wide?.includes(key)"><StretchHorizontal />整行</template
              ><template v-else><Columns2 />并排</template>
            </button>
            <button
              class="icon"
              :disabled="!i"
              :aria-label="'上移' + widgets[key]"
              @click="reorder(i, i - 1)"
            >
              <ArrowUp />
            </button>
            <button
              class="icon"
              :disabled="i === keys.length - 1"
              :aria-label="'下移' + widgets[key]"
              @click="reorder(i, i + 1)"
            >
              <ArrowDown />
            </button>
          </div>
        </div>
      </template>
      <template v-else>
        <small
          >{{
            tab === 1
              ? '最多选择 6 个首页快捷操作。全部移除后隐藏快捷栏。'
              : '前 4 个常用工具也会显示在侧栏。'
          }}拖动或点击箭头排序。</small
        >
        <div class="lines" v-if="selected.length">
          <div
            class="row sortable"
            v-for="(id, i) in selected"
            :key="id"
            draggable="true"
            @dragstart="dragging = id"
            @dragenter.prevent="hover = id"
            @dragover.prevent
            @drop.prevent="drop(id)"
            @dragend="dragging = hover = ''"
            :class="{ over: hover === id }"
          >
            <GripVertical /><span class="grow">{{ names.get(id) }}</span>
            <button
              class="icon"
              :disabled="!i"
              :aria-label="'上移' + names.get(id)"
              @click="reorder(i, i - 1)"
            >
              <ArrowUp />
            </button>
            <button
              class="icon"
              :disabled="i === selected.length - 1"
              :aria-label="'下移' + names.get(id)"
              @click="reorder(i, i + 1)"
            >
              <ArrowDown />
            </button>
            <button class="icon" :aria-label="'移除' + names.get(id)" @click="toggle(selected, id)">
              <X />
            </button>
          </div>
        </div>
        <div class="row wrap choices">
          <button
            v-for="opt in choices.filter((v) => !selected.includes(v.id))"
            :key="opt.id"
            :disabled="tab === 1 && selected.length >= 6"
            @click="toggle(selected, opt.id)"
          >
            <Plus />{{ opt.name }}
          </button>
        </div>
      </template>
    </div>
    <footer>
      <button class="plain" v-if="tab === 0" @click="choose(0)">恢复默认</button>
      <i /><button @click="emit('close')">取消</button>
      <button class="primary" @click="emit('apply', { ...layout, pins, quick })">完成</button>
    </footer>
  </Modal>
</template>
<style scoped>
.layout-window {
  width: min(610px, 96vw);
}
.layout-window :deep(.modal) {
  gap: 14px;
}
.tabs button,
.presets button,
.choices button {
  font-size: 13px;
  padding: 0 10px;
  min-height: 34px;
}
.layout-body {
  display: grid;
  gap: 12px;
  min-width: 0;
}
.mini {
  display: grid;
  grid-template-columns: 1.65fr 1fr;
  gap: 6px;
  padding: 9px;
  border-radius: 12px;
  background: var(--soft);
}
.mini div,
.sortable {
  cursor: grab;
}
.mini div {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 4px;
  color: var(--blue);
  background: var(--tint);
  font-size: 13px;
  font-weight: 600;
  border: 1px solid var(--sky);
  border-radius: 8px;
  min-height: 36px;
}
.full {
  grid-column: 1/-1;
}
.lines {
  display: grid;
  gap: 4px;
}
.lines .row {
  gap: 4px;
  padding: 3px 0;
  border-bottom: 1px solid var(--line);
}
.over {
  outline: 2px dashed var(--blue);
}
.size {
  font-size: 12px;
  min-height: 30px;
  gap: 5px;
  padding: 0 9px;
}
.size[aria-pressed='true'] {
  background: var(--tint);
  color: var(--blue);
}
svg {
  width: 16px;
}
@media (max-width: 490px) {
  .layout-window :deep(.modal) {
    padding: 14px;
  }
  .tabs button,
  .presets button {
    padding: 0 7px;
  }
  .mini {
    grid-template-columns: 1fr 1fr;
  }
  .mini div {
    font-size: 12px;
  }
  .size svg,
  .presets small {
    display: none;
  }
  .lines label {
    font-size: 13px;
  }
}
</style>
