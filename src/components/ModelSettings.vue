<script setup lang="ts">
import { reactive, ref, computed } from 'vue'
import { api, ApiError } from '../api'
import Modal from './Modal.vue'
import type { ModelSettings } from '../diagnostics'
const props = defineProps<{ settings: ModelSettings }>()
const emit = defineEmits<{ close: []; saved: [settings: ModelSettings] }>()
const form = reactive({
  url: props.settings.url,
  model: props.settings.model,
  key: '',
  keyless: props.settings.enabled && !props.settings.hasKey,
  revision: props.settings.revision,
})
const busy = ref(''),
  error = ref(''),
  tested = ref(false)
const reuse = computed(
  () => props.settings.hasKey && props.settings.url === form.url.trim().replace(/\/+$/, ''),
)
const valid = computed(
  () => form.url.trim() && form.model.trim() && (form.keyless || reuse.value || form.key.trim()),
)
function reset() {
  tested.value = false
  error.value = ''
}
async function act(action: 'test' | 'save' | 'restore') {
  if (busy.value) return
  if (action === 'restore' && !confirm('删除在线配置并恢复部署时的模型设置？')) return
  busy.value = action
  error.value = ''
  tested.value = false
  try {
    const path = 'assistant/settings'
    if (action === 'test') {
      await api(path + '/test', 'POST', form, 100000)
      tested.value = true
    } else {
      const result =
        action === 'save'
          ? await api<ModelSettings>(path, 'PUT', form)
          : await api<ModelSettings>(path + '/restore', 'POST', { revision: form.revision })
      emit('saved', result)
    }
  } catch (e) {
    const reasons: Record<number, string> = {
      400: '请检查接口地址、模型名称和密钥',
      409: '配置已变化，请刷新页面后重试',
      422: '请填写可从服务器访问的独立内网地址，或使用部署时指定的地址',
      424: '模型拒绝访问，请核对密钥或模型权限',
      502: '未得到有效回答，请核对网关路径和模型名称',
    }
    error.value = (e instanceof ApiError && reasons[e.status]) || (e as Error).message
  } finally {
    busy.value = ''
  }
}
</script>
<template>
  <Modal title="模型设置" @close="!busy && emit('close')">
    <p>工作助手与诊断复核共用此配置。支持兼容 OpenAI Chat Completions 的服务。</p>
    <p v-if="settings.locked" class="red">原密钥无法解密，请核对服务端主密钥或重新填写。</p>
    <fieldset class="stack" :disabled="!!busy" @input="reset">
      <label
        >接口前缀<input
          v-model="form.url"
          placeholder="https://ai.intra/v1"
          maxlength="512"
          autocomplete="off"
      /></label>
      <small>可设置内网地址或沿用部署地址，自动追加 /chat/completions。建议使用 HTTPS。</small>
      <label
        >模型名称<input v-model="form.model" placeholder="填写网关提供的模型 ID" maxlength="128"
      /></label>
      <label class="check"
        ><input type="checkbox" v-model="form.keyless" @change="form.key = ''" />网关无需密钥</label
      >
      <label v-if="!form.keyless"
        >API 密钥<input
          v-model="form.key"
          type="password"
          maxlength="2048"
          autocomplete="new-password"
          :placeholder="reuse ? '留空沿用当前密钥' : '请输入密钥'"
      /></label>
      <small>测试只发送一条固定测试消息，可能产生调用费用。保存后立即生效。</small>
    </fieldset>
    <p v-if="error" class="red" role="alert">{{ error }}</p>
    <p v-if="tested" role="status">连接成功，模型已返回内容。</p>
    <footer>
      <button v-if="settings.online" :disabled="!!busy" @click="act('restore')">恢复部署配置</button
      ><i />
      <button :disabled="!!busy || !valid" @click="act('test')">
        {{ busy === 'test' ? '测试中…' : '测试连接' }}
      </button>
      <button class="primary" :disabled="!!busy || !valid" @click="act('save')">保存配置</button>
    </footer>
  </Modal>
</template>
<style scoped>
fieldset {
  border: 0;
  padding: 0;
  margin: 0;
  min-width: 0;
}
</style>
