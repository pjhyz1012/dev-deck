<script setup lang="ts">
import { onMounted, onBeforeUnmount, ref, watch } from 'vue'
import {
  EditorView,
  highlightActiveLine,
  highlightActiveLineGutter,
  keymap,
  lineNumbers,
  drawSelection,
  placeholder,
} from '@codemirror/view'
import { Compartment, EditorState, Transaction } from '@codemirror/state'
import { history, historyKeymap, defaultKeymap } from '@codemirror/commands'
import {
  foldGutter,
  foldKeymap,
  foldAll,
  unfoldAll,
  bracketMatching,
  syntaxHighlighting,
  HighlightStyle,
  indentOnInput,
} from '@codemirror/language'
import { searchKeymap, highlightSelectionMatches } from '@codemirror/search'
import { json } from '@codemirror/lang-json'
import { sql, MySQL, PostgreSQL } from '@codemirror/lang-sql'
import { xml } from '@codemirror/lang-xml'
import { tags } from '@lezer/highlight'
import type { ToolId } from '../transforms'

const props = defineProps<{
  text: string
  tool: ToolId
  mode: number
  dark: boolean
  wrap: boolean
  label?: string
  hint: string
  readonly?: boolean
  error?: boolean
}>()
const emit = defineEmits<{ update: [value: string]; run: [] }>()
const host = ref<HTMLDivElement>()
const settings = new Compartment()
let view: EditorView | undefined
const colors = HighlightStyle.define([
  { tag: [tags.keyword, tags.bool, tags.null], color: 'var(--kw)' },
  { tag: [tags.tagName, tags.propertyName, tags.attributeName], color: 'var(--key)' },
  { tag: [tags.number], color: 'var(--number)' },
  { tag: [tags.string, tags.attributeValue], color: 'var(--str)' },
  { tag: [tags.comment], color: 'var(--muted)', fontStyle: 'italic' },
  { tag: [tags.bracket, tags.punctuation, tags.operator], color: 'var(--text)' },
])
function config() {
  const lang = props.error
    ? []
    : props.tool === 'json' || (props.tool === 'diff' && props.mode === 0)
      ? json()
      : props.tool === 'xml'
        ? xml()
        : props.tool === 'sql'
          ? sql({ dialect: props.mode === 0 ? MySQL : props.mode === 1 ? PostgreSQL : undefined })
          : []
  return [
    lang,
    props.wrap ? EditorView.lineWrapping : [],
    placeholder(props.hint),
    EditorView.theme({}, { dark: props.dark }),
  ]
}
function makeState(text: string) {
  return EditorState.create({
    doc: text,
    extensions: [
      lineNumbers(),
      foldGutter(),
      drawSelection(),
      bracketMatching(),
      highlightSelectionMatches(),
      syntaxHighlighting(colors),
      EditorState.readOnly.of(!!props.readonly),
      EditorView.editable.of(!props.readonly),
      EditorView.contentAttributes.of({
        'aria-label': props.label || (props.readonly ? '输出' : '输入'),
        'aria-readonly': String(!!props.readonly),
        role: 'textbox',
        tabindex: '0',
        spellcheck: 'false',
      }),
      props.readonly
        ? []
        : [history(), highlightActiveLine(), highlightActiveLineGutter(), indentOnInput()],
      keymap.of([
        {
          key: 'Mod-Enter',
          run: () => {
            emit('run')
            return true
          },
        },
        ...defaultKeymap,
        ...historyKeymap,
        ...foldKeymap,
        ...searchKeymap,
      ]),
      EditorView.updateListener.of((u) => {
        if (!props.readonly && u.docChanged) emit('update', u.state.doc.toString())
      }),
      settings.of(config()),
    ],
  })
}
onMounted(() => {
  view = new EditorView({ state: makeState(props.text), parent: host.value })
})
watch(
  () => [props.mode, props.hint, props.wrap, props.dark, props.error],
  () => view?.dispatch({ effects: settings.reconfigure(config()) }),
)
watch(
  () => props.text,
  (value) => {
    if (!view || view.state.doc.toString() === value) return
    if (!value || props.readonly) view.setState(makeState(value))
    else
      view.dispatch({
        changes: { from: 0, to: view.state.doc.length, insert: value },
        annotations: Transaction.addToHistory.of(false),
      })
  },
)
function fold(collapse: boolean) {
  if (view) (collapse ? foldAll : unfoldAll)(view)
}
function copySelected() {
  if (!view) return false
  const temp = document.createElement('textarea')
  temp.value = props.text
  temp.style.position = 'fixed'
  temp.style.opacity = '0'
  document.body.append(temp)
  try {
    temp.select()
    return document.execCommand('copy')
  } finally {
    temp.remove()
  }
}
defineExpose({ fold, copySelected })
onBeforeUnmount(() => view?.destroy())
</script>
<template>
  <div ref="host" class="code-pane" :class="{ invalid: error }"></div>
</template>
<style>
.code-pane {
  --kw: #8240b9;
  --key: #1859a6;
  --number: #bd4f0f;
  --str: #057254;
  min-width: 0;
}
.dark .code-pane {
  --key: #94c7ff;
  --number: #ffb079;
  --str: #6fdfb5;
  --kw: #d3a0ff;
}
.code-pane .cm-editor {
  height: clamp(355px, 54vh, 850px);
  background: var(--paper);
  font-size: 14px;
  color: var(--fg);
}
.code-pane .cm-focused {
  outline: none;
}
.code-pane .cm-scroller {
  font-family: 'SFMono-Regular', Consolas, 'Liberation Mono', monospace;
  line-height: 1.72;
}
.code-pane .cm-content {
  padding: 10px 0;
  caret-color: var(--blue);
}
.code-pane .cm-line {
  padding: 0 10px;
}
.code-pane .cm-gutters {
  background: var(--soft);
  color: var(--muted);
  border-right: 1px solid var(--line);
  font-size: 12px;
}
.code-pane .cm-lineNumbers .cm-gutterElement {
  min-width: 29px;
}
.code-pane :is(.cm-activeLine, .cm-activeLineGutter) {
  background: color-mix(in srgb, var(--blue) 6%, transparent);
}
.code-pane .cm-placeholder {
  color: var(--muted);
}
.code-pane .cm-cursor {
  border-left-color: var(--blue);
}
.code-pane .cm-foldPlaceholder {
  background: var(--tint);
  color: var(--blue);
}
.code-pane.invalid .cm-editor {
  color: var(--red);
}
.code-pane .cm-panels {
  background: var(--soft);
  color: var(--fg);
  max-width: 100%;
}
.code-pane .cm-search input {
  max-width: 100%;
}
@media (max-width: 725px) {
  .code-pane .cm-editor {
    height: 32vh;
    min-height: 215px;
  }
}
</style>
