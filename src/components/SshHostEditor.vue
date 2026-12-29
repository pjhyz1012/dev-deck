<script setup lang="ts">
import { ref, watch } from 'vue'
import { Fingerprint } from '@lucide/vue'
import Modal from './Modal.vue'
import { api } from '../api'
import { hostError, type Host } from '../ssh'
const props = defineProps<{ entry?: Host; groups: string[] }>()
const emit = defineEmits<{ close: []; saved: [host: Host] }>()
const draft = ref<Host>(
  props.entry
    ? { ...props.entry }
    : { id: '', revision: '', name: '', group: '', host: '', port: 22, username: '', fingerprint: '' },
)
const error = ref('')
const busy = ref(false)
const verified = ref(false)
watch(
  () => [draft.value.host, draft.value.port],
  () => {
    draft.value.fingerprint = ''
    error.value = ''
  },
)
watch(
  () => draft.value.fingerprint,
  () => (verified.value = false),
)
async function read() {
  busy.value = true
  error.value = ''
  try {
    const { host, port } = draft.value
    const data = await api<{ fingerprint: string }>('ssh/fingerprint', 'POST', { host, port })
    draft.value.fingerprint = data.fingerprint
    verified.value = false
  } catch (e) {
    error.value = hostError(e)
  } finally {
    busy.value = false
  }
}
async function save() {
  if (!verified.value || busy.value) return
  busy.value = true
  error.value = ''
  try {
    emit('saved', await api<Host>('ssh/hosts', 'POST', draft.value))
  } catch (e) {
    error.value = hostError(e)
  } finally {
    busy.value = false
  }
}
</script>
<template>
  <Modal :title="entry ? '编辑 SSH 主机' : '添加 SSH 主机'" @close="!busy && emit('close')">
    <form class="stack" @submit.prevent="save" autocomplete="off">
      <div class="fields">
        <label
          >主机名称<input required maxlength="80" v-model.trim="draft.name" placeholder="订单应用 01"
        /></label>
        <label
          >主机分组<input
            maxlength="48"
            list="ssh-groups"
            v-model.trim="draft.group"
            placeholder="如 测试环境"
        /></label>
        <datalist id="ssh-groups"><option v-for="g in groups" :key="g" :value="g" /></datalist>
      </div>
      <div class="target">
        <label
          >主机地址<input
            required
            maxlength="253"
            :disabled="busy"
            v-model.trim="draft.host"
            placeholder="内网 IP 或域名"
        /></label>
        <label
          >SSH 端口<input
            type="number"
            required
            min="1"
            max="65535"
            :disabled="busy"
            v-model.number="draft.port"
        /></label>
      </div>
      <label
        >SSH 用户名<input required maxlength="64" v-model.trim="draft.username" placeholder="如 deploy"
      /></label>
      <div class="row wrap">
        <b class="grow">服务器身份</b
        ><button type="button" @click="read" :disabled="busy || !draft.host || !draft.port">
          <Fingerprint />读取主机指纹
        </button>
      </div>
      <label
        >SHA256 指纹<input
          class="key"
          aria-label="SHA256 指纹"
          required
          :disabled="busy"
          v-model.trim="draft.fingerprint"
          maxlength="50"
          placeholder="可直接粘贴管理员提供的指纹"
      /></label>
      <code v-if="draft.fingerprint">{{ draft.fingerprint }}</code>
      <p>读取时不提交密码或私钥。请通过服务器控制台或管理员核对指纹，指纹异常时停止连接。</p>
      <label class="check"
        ><input
          type="checkbox"
          v-model="verified"
          required
          :disabled="!draft.fingerprint"
        />已通过可信渠道核对主机指纹</label
      >
      <p v-if="error" role="alert" class="red">{{ error }}</p>
      <footer>
        <button type="button" :disabled="busy" @click="emit('close')">取消</button
        ><button class="primary" :disabled="busy || !verified">保存主机</button>
      </footer>
    </form>
  </Modal>
</template>
<style scoped>
.target {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 100px;
  gap: 12px;
}
label {
  min-width: 0;
}
code,
.key {
  font: 13px/1.5 monospace;
  overflow-wrap: anywhere;
}
code {
  padding: 8px;
  color: var(--blue);
  background: var(--tint);
  border-radius: 8px;
}
p {
  font-size: 13px;
  line-height: 1.6;
}
</style>
