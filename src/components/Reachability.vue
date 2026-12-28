<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { Radio, Play } from '@lucide/vue'
import { api, ApiError } from '../api'
import type { Target } from '../request'
import type { Development } from '../development'
const props = defineProps<{ dev: Development }>()
defineEmits<{ setup: [] }>()
const project = ref(props.dev.selected)
watch(
  () => props.dev.selected,
  (id) => {
    if (!project.value) project.value = id
  },
)
const options = ref<Target[]>([])
const choice = ref('')
const target = computed(() => options.value.find((t) => t.id === choice.value))
const path = ref('/health')
const busy = ref(false)
const error = ref('')
const history = ref<{ at: string; url: string; status: number; elapsed: number; bytes: number }[]>([])
let seq = 0
watch(
  project,
  async (id) => {
    const ticket = ++seq
    choice.value = ''
    options.value = []
    error.value = ''
    if (!id) return
    busy.value = true
    try {
      const items = await api<Target[]>('projects/' + id + '/debug')
      if (seq !== ticket) return
      options.value = items
      choice.value = (items.find((t) => t.stage !== 'PROD') || items[0])?.id || ''
    } catch (e) {
      if (seq === ticket) error.value = (e as Error).message
    } finally {
      if (seq === ticket) busy.value = false
    }
  },
  { immediate: true },
)
async function check() {
  const t = target.value
  if (!t || busy.value || !path.value.startsWith('/')) return
  const url = t.stage + ' · ' + t.name + ' · ' + t.base + path.value
  if (t.stage === 'PROD' && !confirm('确认向生产环境发送一次 GET 请求？\n' + url)) return
  busy.value = true
  error.value = ''
  try {
    const response = await api<{ status: number; elapsed: number; bytes: number }>(
      'projects/' + project.value + '/debug/' + t.id + '/check',
      'POST',
      { revision: t.revision, path: path.value, confirmed: t.stage === 'PROD' },
    )
    history.value = [
      { ...response, url, at: new Date().toLocaleTimeString('zh-CN') },
      ...history.value,
    ].slice(0, 8)
  } catch (e) {
    error.value =
      e instanceof ApiError && e.status === 400 ? '请输入有效的相对路径' : (e as Error).message
  } finally {
    busy.value = false
  }
}
</script>
<template>
  <article class="panel">
    <h2><Radio />接口连通性</h2>
    <p>
      仅向已配置的 API 地址发送一次 GET 请求，不跟随重定向。收到 HTTP
      响应表示可以连接，业务状态请结合响应码判断。
    </p>
    <label
      >检查项目<select v-model="project" :disabled="busy">
        <option v-for="p in dev.list" :key="p.id" :value="p.id">{{ p.name }}</option>
      </select></label
    >
    <template v-if="options.length">
      <label
        >检查目标<select v-model="choice" :disabled="busy">
          <option v-for="t in options" :key="t.id" :value="t.id">
            {{ t.stage }} · {{ t.name }} · {{ t.base }}
          </option>
        </select></label
      >
      <label
        >接口路径<input v-model.trim="path" maxlength="4096" placeholder="/health" :disabled="busy"
      /></label>
      <div class="row wrap">
        <button class="primary" @click="check" :disabled="busy || !path.startsWith('/')">
          <Play />{{ busy ? '检查中…' : '检查连通性' }}</button
        ><small>不带认证信息，不保存响应正文。</small>
      </div>
    </template>
    <p v-else-if="!busy">
      请在环境管理登记服务，并将其地址加入 API_BASES。<button class="plain" @click="$emit('setup')">
        前往环境管理
      </button>
    </p>
    <p role="alert" v-if="error" class="red">{{ error }}</p>
    <div class="row wrap probe" v-for="(item, i) in history" :key="i">
      <b :class="{ red: item.status >= 400 }">HTTP {{ item.status }}</b
      ><span class="grow">{{ item.url }}</span>
      <small>{{ item.elapsed }} ms · {{ item.bytes }} B · {{ item.at }}</small>
    </div>
  </article>
</template>
<style scoped>
.probe {
  border-top: 1px solid var(--line);
  padding-top: 12px;
}
.probe span {
  min-width: min(100%, 180px);
}
</style>
