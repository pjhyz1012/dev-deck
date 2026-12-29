<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { Activity, Trash2 } from '@lucide/vue'
import { api, ApiError } from '../api'
import { checkUrl } from '../model'
import { stages, apiLabels, apiLevel, baseAddress, healthLabels, type Entry } from '../environments'
import Modal from './Modal.vue'
const props = defineProps<{
  entry: Entry
  names: string[]
  bases: string[]
  apiBases: string[]
  writeBases: string[]
  path: string
}>()
const emit = defineEmits<{ close: []; saved: [] }>()
const form = ref({ ...props.entry, apiAccess: props.entry.apiAccess ?? 'INHERIT' })
const address = computed(() => baseAddress(form.value.base))
const preset = computed(() => props.bases.includes(address.value))
const suggestions = computed(() => [...new Set([...props.bases, ...props.apiBases])])
const inherited = computed(() => apiLevel(address.value, 'INHERIT', props.apiBases, props.writeBases))
const writeConsent = ref(props.entry.apiAccess === 'WRITE')
const checking = ref(false)
const result = ref<{
  health: keyof typeof healthLabels
  detail: string
  elapsed: number
  version: string
  commit: string
}>()
watch(
  () => [form.value.base, form.value.stage],
  ([base, stage], [oldBase, oldStage]) => {
    if (baseAddress(base) !== baseAddress(oldBase) || stage !== oldStage) {
      form.value.apiAccess = 'NONE'
      writeConsent.value = false
    }
  },
)
watch(
  () => form.value.apiAccess,
  () => {
    writeConsent.value = false
  },
)
watch(
  () => [form.value.base, form.value.type, form.value.stage],
  () => {
    result.value = undefined
    error.value = ''
  },
)
const error = ref('')
const deleting = ref(false)
const busy = ref(false)
function close() {
  if (busy.value || checking.value) return
  if (deleting.value) deleting.value = false
  else emit('close')
}
function validateBase() {
  const base = address.value
  if (!checkUrl(base) || /[?#]/.test(base))
    throw Error('请填写 HTTP(S) 基础地址，不含账号、查询参数或片段。')
  if (/\/(actuator\/(health|info)|health)$/i.test(base) && form.value.type !== 'MANUAL')
    throw Error('请填写服务基础地址，检查时会自动追加健康检查路径。')
}
function failure(e: unknown) {
  if (e instanceof ApiError) {
    if (e.status === 422)
      return '请确认服务域名能从工作台解析到内网地址。不能直接使用本机或链路本地地址。'
    if (e.status === 409) return '该服务在此环境已存在，或记录已被修改，请刷新核对。'
    if (e.status === 400)
      return '请核对名称、提交号和基础地址。路径请使用字母、数字、点、短横线、下划线或波浪线。'
  }
  return (e as Error).message
}
async function preview() {
  if (busy.value || checking.value || form.value.type === 'MANUAL') return
  error.value = ''
  result.value = undefined
  try {
    validateBase()
    const { type, stage } = form.value
    if (stage === 'PROD' && !confirm('确认向生产环境发送健康检查请求？\n' + address.value)) return
    checking.value = true
    result.value = await api(props.path + '/preview', 'POST', {
      base: address.value,
      type,
      stage,
      confirmed: stage === 'PROD',
    })
  } catch (e) {
    error.value = failure(e)
  } finally {
    checking.value = false
  }
}
async function save() {
  if (busy.value || checking.value) return
  const e = form.value
  error.value = ''
  busy.value = true
  try {
    if (deleting.value) await api(props.path + '/' + e.id + '?revision=' + e.revision, 'DELETE')
    else {
      if (!e.name) throw Error('填写服务名称')
      if ([e.docs, e.config, e.logs, e.base].some((v) => v && !checkUrl(v)))
        throw Error('请使用 HTTP(S) 地址，不要在地址中填写用户名或密码')
      if (e.type !== 'MANUAL' || e.apiAccess === 'READ' || e.apiAccess === 'WRITE') validateBase()
      if (e.apiAccess === 'WRITE' && !writeConsent.value) throw Error('请先确认允许此环境执行写入请求。')
      if (e.commit && !/^[a-f0-9]{7,64}$/i.test(e.commit)) throw Error('请填写 7 至 64 位十六进制提交号')
      const linked = e.type !== 'MANUAL' || e.apiAccess === 'READ' || e.apiAccess === 'WRITE'
      await api(props.path + (e.apiAccess === 'WRITE' ? '?confirmWrite=true' : ''), 'POST', {
        ...e,
        base: linked ? address.value : e.base,
        onlineCheck: e.type !== 'MANUAL' && !preset.value,
      })
    }
    emit('saved')
  } catch (err) {
    error.value = failure(err)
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
            >部署环境<select v-model="form.stage" :disabled="checking || busy">
              <option v-for="stage in stages" :key="stage">{{ stage }}</option>
            </select></label
          >
        </div>
        <label
          >服务地址
          <input
            type="url"
            aria-label="服务地址"
            :required="form.type !== 'MANUAL' || ['READ', 'WRITE'].includes(form.apiAccess)"
            :disabled="checking || busy"
            v-model.trim="form.base"
            maxlength="1024"
            list="known-service-bases"
            placeholder="如 https://orders.intra:8443/order"
          />
        </label>
        <datalist id="known-service-bases">
          <option v-for="url in suggestions" :key="url" :value="url" />
        </datalist>
        <div class="access">
          <div class="fields">
            <label
              >检查方式<select aria-label="检查方式" v-model="form.type" :disabled="checking || busy">
                <option value="MANUAL">手动登记</option>
                <option value="ACTUATOR">Spring Boot</option>
                <option value="HEALTH">通用健康检查</option>
              </select></label
            >
            <label
              >API 调试<select
                aria-label="API 调试权限"
                v-model="form.apiAccess"
                :disabled="checking || busy || !address"
              >
                <option value="NONE">关闭</option>
                <option value="READ">只读 GET</option>
                <option value="WRITE">允许读写</option>
                <option v-if="inherited !== 'NONE' || form.apiAccess === 'INHERIT'" value="INHERIT">
                  跟随部署 · {{ apiLabels[inherited] }}
                </option>
              </select></label
            >
          </div>
          <small v-if="form.type === 'MANUAL'">仅登记版本，不主动发起健康检查。</small>
          <template v-else>
            <small
              >填写内网基础地址，自动追加
              {{
                form.type === 'ACTUATOR' ? '/actuator/health 和 /actuator/info' : '/health'
              }}。保存后仅为此环境启用检查。</small
            >
            <div class="row wrap">
              <button type="button" @click="preview" :disabled="checking || busy || !address">
                <Activity />{{ checking ? '测试中…' : '测试连接' }}
              </button>
              <span role="status" v-if="result" :class="{ red: result.health !== 'UP' }">
                {{ healthLabels[result.health] }} · {{ result.elapsed }} ms
                {{ result.version ? ' · ' + result.version : '' }}
              </span>
            </div>
            <small v-if="result">{{ result.detail }} · 仅预览，未写入记录</small>
          </template>
          <label class="check" v-if="form.apiAccess === 'WRITE'">
            <input type="checkbox" required aria-label="确认允许写入" v-model="writeConsent" />
            确认允许 {{ form.stage }} 环境写入，发送时仍需确认
          </label>
          <small v-if="form.apiAccess === 'READ' || form.apiAccess === 'WRITE'"
            >权限覆盖此地址下的接口。更换服务地址或部署环境后需重新授权。</small
          >
        </div>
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
          :disabled="busy || checking"
          @click="deleting = true"
        >
          <Trash2 />删除配置</button
        ><i />
        <button type="button" :disabled="busy || checking" @click="close">取消</button>
        <button :class="deleting ? 'danger' : 'primary'" :disabled="busy || checking">
          {{ deleting ? '确认删除' : '保存环境' }}
        </button>
      </footer>
    </form>
  </Modal>
</template>
<style scoped>
.access {
  display: grid;
  gap: 12px;
  min-width: 0;
  grid-template-columns: minmax(0, 1fr);
  border-radius: 12px;
  padding: 14px;
  background: var(--soft);
  border: 1px solid var(--line);
}
.access select {
  background: var(--paper);
}
.access small,
.access span {
  overflow-wrap: anywhere;
  line-height: 1.55;
}
.access span {
  font-size: 13px;
  color: var(--blue);
}
.access span.red {
  color: var(--red);
}
@media (max-width: 460px) {
  .access .fields {
    grid-template-columns: minmax(0, 1fr);
  }
}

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
