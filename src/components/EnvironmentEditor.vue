<script setup lang="ts">
import { ref } from 'vue'
import { Trash2 } from '@lucide/vue'
import { api, ApiError } from '../api'
import { checkUrl } from '../model'
import { stages, type Entry } from '../environments'
import Modal from './Modal.vue'
const props = defineProps<{ entry: Entry; names: string[]; bases: string[]; path: string }>()
const emit = defineEmits<{ close: []; saved: [] }>()
const form = ref({ ...props.entry })
const error = ref('')
const deleting = ref(false)
const busy = ref(false)
function close() {
  if (busy.value) return
  if (deleting.value) deleting.value = false
  else emit('close')
}
function changeMode() {
  if (form.value.type !== 'MANUAL' && !props.bases.includes(form.value.base)) form.value.base = ''
}
async function save() {
  if (busy.value) return
  const e = form.value
  error.value = ''
  busy.value = true
  try {
    if (deleting.value) await api(props.path + '/' + e.id + '?revision=' + e.revision, 'DELETE')
    else {
      if (!e.name) throw Error('填写服务名称')
      if ([e.docs, e.config, e.logs, e.base].some((v) => v && !checkUrl(v)))
        throw Error('请使用 HTTP(S) 地址，不要在地址中填写用户名或密码')
      if (e.type !== 'MANUAL' && !props.bases.includes(e.base)) throw Error('请选择允许检查的服务地址')
      if (e.commit && !/^[a-f0-9]{7,64}$/i.test(e.commit)) throw Error('请填写 7 至 64 位十六进制提交号')
      await api(props.path, 'POST', e)
    }
    emit('saved')
  } catch (err) {
    error.value =
      err instanceof ApiError && err.status === 409
        ? '该服务在此环境已存在，或记录已被修改，请刷新核对。'
        : err instanceof ApiError && err.status === 400
          ? '请核对服务名称、地址和提交号。'
          : (err as Error).message
  } finally {
    busy.value = false
  }
}
</script>
<template>
  <Modal :title="form.id ? '编辑服务环境' : '添加服务环境'" @close="close">
    <form class="stack" @submit.prevent="save">
      <p v-if="deleting">
        确认删除「{{ form.name }} · {{ form.stage }}」的配置和最近检查记录？不会操作远端服务。
      </p>
      <template v-else>
        <div class="fields">
          <label
            >服务名称<input
              required
              maxlength="100"
              placeholder="如 订单服务"
              list="service-list"
              v-model.trim="form.name"
          /></label>
          <datalist id="service-list">
            <option v-for="name in names" :key="name" :value="name" />
          </datalist>
          <label
            >部署环境<select v-model="form.stage">
              <option v-for="stage in stages" :key="stage">{{ stage }}</option>
            </select></label
          >
        </div>
        <label
          >检查方式<select v-model="form.type" @change="changeMode">
            <option value="MANUAL">手动登记 · 不发起请求</option>
            <option value="ACTUATOR" :disabled="!bases.length">
              Spring Boot · /actuator/health 和 /actuator/info
            </option>
            <option value="HEALTH" :disabled="!bases.length">通用 · /health</option>
          </select></label
        >
        <label
          >服务地址
          <input
            v-if="form.type === 'MANUAL'"
            type="url"
            maxlength="1024"
            v-model.trim="form.base"
            placeholder="可选，仅作快捷链接"
          />
          <select v-else required v-model="form.base">
            <option disabled value="">选择服务端允许的地址</option>
            <option v-for="url in bases" :key="url">{{ url }}</option>
          </select>
        </label>
        <small v-if="!bases.length">在服务端设置 SERVICE_BASES 后可启用健康检查。</small>
        <div class="fields">
          <label
            >版本号<input v-model.trim="form.version" placeholder="如 1.2.0" maxlength="100"
          /></label>
          <label
            >Git 提交号<input v-model.trim="form.commit" placeholder="短号或完整 SHA" maxlength="64"
          /></label>
        </div>
        <small v-if="form.type !== 'MANUAL'"
          >手填版本和提交号仅在未检测到对应值时显示。保存后需重新检查。</small
        >
        <details :open="!!(form.docs || form.config || form.logs)">
          <summary>快捷入口 · 可选</summary>
          <label>Swagger 地址<input type="url" v-model.trim="form.docs" maxlength="1024" /></label>
          <label>配置中心地址<input type="url" v-model.trim="form.config" maxlength="1024" /></label>
          <label>日志平台地址<input type="url" v-model.trim="form.logs" maxlength="1024" /></label>
        </details>
        <small>同名服务在不同环境中并排展示。请勿在地址中填写令牌。</small>
      </template>
      <p v-if="error" role="alert" class="red">{{ error }}</p>
      <footer>
        <button
          type="button"
          class="plain red"
          v-if="form.id && !deleting"
          :disabled="busy"
          @click="deleting = true"
        >
          <Trash2 />删除配置</button
        ><i />
        <button type="button" :disabled="busy" @click="close">取消</button>
        <button :class="deleting ? 'danger' : 'primary'" :disabled="busy">
          {{ deleting ? '确认删除' : '保存环境' }}
        </button>
      </footer>
    </form>
  </Modal>
</template>
<style scoped>
label,
select,
input {
  min-width: 0;
  max-width: 100%;
}
summary {
  cursor: pointer;
  color: var(--blue);
}
details label {
  margin-top: 10px;
}
p {
  overflow-wrap: anywhere;
}
</style>
