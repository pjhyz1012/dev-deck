<script setup lang="ts">
import { ref, computed } from 'vue'
import Modal from './Modal.vue'
import type { Project } from '../development'
import type { TraceSource } from '../traces'
import { api, ApiError } from '../api'
const props = defineProps<{
  projects: Project[]
  selected: string
  stage?: string
  source?: TraceSource
}>()
const emit = defineEmits<{ close: []; saved: [source?: TraceSource] }>()
const old = props.source
const project = ref(old?.projectId || props.selected || props.projects[0]?.id || '')
const environment = ref(old?.environment || props.stage || 'TEST'),
  url = ref(old?.url || ''),
  services = ref(old?.services.join('\n') || '')
const token = ref(''),
  anonymous = ref(!!old && !old.hasToken),
  busy = ref(''),
  error = ref(''),
  tested = ref(false)
const reuse = computed(() => old?.hasToken && old.url === url.value.trim().replace(/\/+$/, ''))
const valid = computed(
  () =>
    project.value &&
    environment.value.trim() &&
    url.value.trim() &&
    services.value.trim() &&
    (anonymous.value || reuse.value || token.value.trim()),
)
async function act(action: 'test' | 'save' | 'delete') {
  if (busy.value) return
  if (action === 'delete' && !confirm('删除该环境的连接？已生成的链路报告会保留。')) return
  busy.value = action
  error.value = ''
  tested.value = false
  try {
    const data = {
      projectId: project.value,
      environment: environment.value,
      url: url.value,
      services: services.value.trim().split(/[,，\s]+/),
      id: old?.id,
      revision: old?.revision,
      anonymous: anonymous.value,
      token: token.value,
    }
    const path = 'traces/sources'
    if (action === 'delete' && old) {
      await api(path + '/' + old.id + '?revision=' + old.revision, 'DELETE')
      emit('saved')
    } else if (action === 'test') {
      await api(path + '/test', 'POST', data)
      tested.value = true
    } else emit('saved', await api<TraceSource>(path, 'PUT', data))
  } catch (e) {
    const messages: Record<number, string> = {
      400: '请检查环境、服务名、接口地址和令牌格式。',
      404: '请检查项目和 GraphQL 入口路径。',
      409: '同一项目环境已存在或配置已更新，请刷新后再试。',
      412: '无法解密旧令牌，请重新输入。',
      422: '请填写工作台服务器可以访问的独立内网地址。',
      502: '未收到有效的 queryTrace 响应，请核对地址和接口版本。',
    }
    error.value = (e instanceof ApiError && messages[e.status]) || (e as Error).message
  } finally {
    busy.value = ''
  }
}
function resetTest() {
  tested.value = false
  error.value = ''
}
</script>
<template>
  <Modal title="SkyWalking 连接" @close="!busy && emit('close')">
    <fieldset class="stack" :disabled="!!busy" @input="resetTest">
      <label
        >所属项目<select aria-label="所属项目" v-model="project" :disabled="!!old">
          <option v-for="p in projects" :key="p.id" :value="p.id">{{ p.name }}</option>
        </select></label
      >
      <label>环境名<input v-model.trim="environment" maxlength="48" placeholder="TEST / PROD" /></label>
      <label
        >GraphQL 地址<input
          v-model="url"
          maxlength="512"
          placeholder="https://oap.intra/graphql"
          autocomplete="off"
      /></label>
      <label
        >服务名称<textarea v-model="services" rows="3" placeholder="gateway&#10;order-service" />
      </label>
      <small>填写准确的 serviceCode，每行一个，最多 32 个。只保留列表内的服务。</small>
      <label class="check"
        ><input type="checkbox" v-model="anonymous" @change="token = ''" />无需认证</label
      >
      <label v-if="!anonymous"
        >Bearer 令牌<input
          v-model="token"
          type="password"
          maxlength="2048"
          autocomplete="new-password"
          :placeholder="reuse ? '留空沿用已保存的令牌' : '仅填写令牌，建议使用 HTTPS'"
      /></label>
      <small>测试只查询固定的示例 ID，验证接口格式和访问权限。保存后立即生效。</small>
    </fieldset>
    <p v-if="error" role="alert" class="red">{{ error }}</p>
    <p v-if="tested" role="status">连接成功，请用实际 Trace ID 核对服务名称。</p>
    <footer>
      <button v-if="old" class="red" :disabled="!!busy" @click="act('delete')">删除连接</button><i />
      <button :disabled="!!busy || !valid" @click="act('test')">
        {{ busy === 'test' ? '测试中…' : '测试连接' }}
      </button>
      <button class="primary" :disabled="!!busy || !valid" @click="act('save')">保存连接</button>
    </footer>
  </Modal>
</template>
<style scoped>
fieldset {
  padding: 0;
  margin: 0;
  border: none;
  min-width: 0;
}
</style>
