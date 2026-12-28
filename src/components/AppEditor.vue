<script setup lang="ts">
import { ref } from 'vue'
import { brands, checkUrl, environments, type Shortcut } from '../model'
import Modal from './Modal.vue'
const props = defineProps<{ app: Shortcut; existing: boolean; groups: string[] }>()
const emit = defineEmits<{ close: []; save: [app: Shortcut]; remove: [] }>()
const draft = ref({ ...props.app, urls: { ...props.app.urls } })
const error = ref('')
const deleting = ref(false)
function submit() {
  const item = draft.value
  if (!item.name.trim() || !item.group.trim()) {
    error.value = '请输入名称和分组'
    return
  }
  const urls: Shortcut['urls'] = {}
  for (const env of environments) {
    const value = item.urls[env]?.trim()
    if (!value) continue
    if (!checkUrl(value)) {
      error.value = env + ' 地址请使用不含账号密码的 http:// 或 https:// 链接'
      return
    }
    urls[env] = value
  }
  if (!Object.keys(urls).length) {
    error.value = '请至少填写一个访问地址'
    return
  }
  emit('save', { ...item, name: item.name.trim(), group: item.group.trim(), urls })
}
</script>
<template>
  <Modal :title="existing ? '配置应用' : '添加应用'" @close="emit('close')">
    <form @submit.prevent="submit" class="stack">
      <div class="fields">
        <label
          >应用名称<input
            required
            autofocus
            maxlength="40"
            v-model="draft.name"
            placeholder="如 API 网关"
        /></label>
        <label
          >分组<input required maxlength="24" list="groups" v-model="draft.group" /><datalist
            id="groups"
          >
            <option v-for="group in groups" :key="group">{{ group }}</option>
          </datalist></label
        >
      </div>
      <div class="fields">
        <label
          >应用图标<select v-model="draft.icon">
            <option value="">名称首字</option>
            <option v-for="logo in brands" :key="logo">{{ logo }}</option>
          </select></label
        >
        <label class="check"><input type="checkbox" v-model="draft.pinned" />在首页显示</label>
      </div>
      <p>至少填写一个地址。仅保存在本浏览器，请勿填写密钥。</p>
      <label v-for="env in environments" :key="env" class="address"
        ><span :class="{ red: env === 'PROD' }">{{ env }}</span
        ><input v-model="draft.urls[env]" placeholder="https://" spellcheck="false"
      /></label>
      <p class="red" v-if="error" role="alert">{{ error }}</p>
      <footer v-if="deleting">
        <span>确认删除此应用？</span><button type="button" @click="deleting = false">返回</button
        ><button class="danger" type="button" @click="emit('remove')">确认删除</button>
      </footer>
      <footer v-else>
        <button v-if="existing" type="button" class="plain red" @click="deleting = true">删除应用</button
        ><i /><button type="button" @click="emit('close')">取消</button
        ><button class="primary">保存应用</button>
      </footer>
    </form>
  </Modal>
</template>
