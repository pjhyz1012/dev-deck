<script setup lang="ts">
import { onMounted, ref, computed, watch } from 'vue'
import { Activity, RefreshCw, CircleCheck, MinusCircle } from '@lucide/vue'
import { api, serverMode } from '../api'
import type { Development } from '../development'
defineEmits<{ jenkins: [] }>()
const props = defineProps<{ dev: Development; interval: number; issues: string[]; failed: string[] }>()
type Item = { key: string; label: string; configured: boolean; detail: string }
const rows = ref<Item[]>([])
const busy = ref(false)
const checking = ref('')
const result = ref<Record<string, string>>({})
const error = ref('')
const at = ref('')
const projectId = ref(props.dev.selected)
watch(
  () => props.dev.selected,
  (id) => {
    if (!projectId.value) projectId.value = id
  },
)
const project = computed(() => props.dev.list.find((p) => p.id === projectId.value))
const linked = computed(() => ({ gitlab: !!project.value?.gitlabId, jenkins: !!project.value?.jobPath }))
async function refresh() {
  busy.value = true
  result.value = {}
  error.value = ''
  try {
    if (serverMode) rows.value = await api<Item[]>('system/status')
    else {
      const key = 'devdeck.check.' + Date.now()
      localStorage.setItem(key, 'ok')
      const ok = localStorage.getItem(key) === 'ok'
      localStorage.removeItem(key)
      rows.value = [
        { key: 'storage', label: '浏览器存储', configured: ok, detail: ok ? '读写正常' : '无法保存' },
      ]
    }
    at.value = new Date().toLocaleTimeString('zh-CN')
  } catch (e) {
    error.value = serverMode ? (e as Error).message : '浏览器存储不可用，请导出备份并检查存储权限'
  } finally {
    busy.value = false
  }
}
async function check(key: string) {
  if ((key !== 'gitlab' && key !== 'jenkins') || !linked.value[key]) return
  const id = projectId.value
  checking.value = key
  try {
    await api('projects/' + id + (key === 'gitlab' ? '/git/commits' : '/builds'))
    if (projectId.value === id) result.value[key] = '读取成功'
  } catch (e) {
    if (projectId.value === id) result.value[key] = (e as Error).message
  } finally {
    checking.value = ''
  }
}
onMounted(refresh)
</script>
<template>
  <section class="panel diagnostics">
    <header class="wrap">
      <h2><Activity />系统与集成</h2>
      <button :disabled="busy || !!checking" @click="refresh"><RefreshCw />刷新配置</button>
    </header>
    <small
      >DevDeck v1.8.0 · {{ serverMode ? '服务端版' : '本地版' }}
      <template v-if="at">· {{ at }} 检查</template></small
    >
    <p v-if="serverMode">“已配置”仅表示配置存在。可手动读取当前项目的提交或构建，验证连接。</p>
    <label v-if="serverMode && dev.list.length"
      >验证项目<select :disabled="!!checking" v-model="projectId" @change="result = {}">
        <option v-for="p in dev.list" :key="p.id" :value="p.id">{{ p.name }}</option>
      </select></label
    >
    <p class="red" role="alert" v-if="error">{{ error }}</p>
    <template v-else>
      <div v-for="item in rows" :key="item.key" class="entry">
        <div class="row wrap">
          <component
            :is="item.configured ? CircleCheck : MinusCircle"
            :class="{ ok: item.configured }"
          />
          <b>{{ item.label }}</b><i />
          <small>{{
            item.configured ? (['database', 'storage'].includes(item.key) ? '正常' : '已配置') : '未启用'
          }}</small>
          <button v-if="item.key === 'jenkins'" @click="$emit('jenkins')">配置与授权</button>
          <button
            v-if="
              item.configured && (item.key === 'gitlab' || item.key === 'jenkins') && linked[item.key]
            "
            :aria-label="'验证 ' + item.label"
            :disabled="!!checking || busy"
            @click="check(item.key)"
          >
            {{ checking === item.key ? '验证中…' : '验证' }}
          </button>
        </div>
        <small v-if="item.detail">{{ item.detail }}</small>
        <p v-if="result[item.key]" :class="result[item.key] === '读取成功' ? 'ok' : 'red'">
          {{ result[item.key] }}
        </p>
      </div>
      <template v-if="serverMode"
        ><p>消息提醒 · {{ interval ? '每轮结束后约 ' + interval + ' 秒再次检查' : '仅手动检查' }}</p>
        <p v-for="msg in issues" :key="msg" class="red">{{ msg }}</p>
        <p v-if="failed.length" class="red">上次群推送失败 · {{ failed.join('、') }}</p></template
      >
    </template>
  </section>
</template>
<style scoped>
.diagnostics {
  gap: 12px;
}
.entry {
  display: grid;
  gap: 4px;
  border-top: 1px solid var(--line);
  padding-top: 10px;
}
.entry svg {
  color: var(--muted);
}
.entry b {
  font-weight: 550;
}
.entry .ok {
  color: var(--green, #16956d);
}
.entry button {
  font-size: 12px;
  min-height: 28px;
  padding: 0 9px;
}
.entry > small,
.entry p {
  padding-left: 27px;
  overflow-wrap: anywhere;
}
</style>
