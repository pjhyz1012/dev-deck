<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { Play } from '@lucide/vue'
import { api, ApiError } from '../api'
import { uid } from '../model'
import { reason, type Field, type Grant, type Run, type Settings } from '../jenkins'
import Modal from './Modal.vue'
const props = defineProps<{ grant: Grant; settings: Settings }>()
const emit = defineEmits<{ close: []; submitted: [run?: Run] }>()
const fields = ref<Field[]>(),
  values = ref<Record<string, string>>(Object.create(null))
const error = ref(''),
  review = ref(false),
  busy = ref(false)
const requestId = uid()
onMounted(async () => {
  try {
    const data = await api<{ path: string; fields: Field[] }>('jenkins/grants/' + props.grant.id)
    if (data.path !== props.grant.path) throw Error('任务路径已更改，请重新授权。')
    fields.value = data.fields
    for (const f of data.fields) values.value[f.name] = f.initial
  } catch (e) {
    error.value = reason(e)
  }
})
function close() {
  if (!busy.value) emit('close')
}
async function submit() {
  if (!review.value || busy.value || !fields.value) return
  busy.value = true
  try {
    const result = await api<Run>(
      'jenkins/runs',
      'POST',
      {
        grantId: props.grant.id,
        path: props.grant.path,
        requestId,
        parameters: values.value,
        confirmed: true,
      },
      40000,
    )
    emit('submitted', result)
  } catch (e) {
    if (!(e instanceof ApiError) || e.status >= 500) {
      emit('submitted')
      return
    }
    error.value = reason(e)
  } finally {
    busy.value = false
  }
}
</script>
<template>
  <Modal :title="review ? '确认构建' : '发起构建'" @close="close">
    <div class="stack">
      <div class="target">
        <small>{{ settings.username }} · {{ settings.url }}</small
        ><b>{{ grant.path }}</b>
      </div>
      <p v-if="error" role="alert" class="red">{{ error }}</p>
      <template v-else-if="fields">
        <small v-if="fields.length === 0">此任务无需参数</small>
        <template v-for="f of fields" :key="f.name">
          <div class="review" v-if="review">
            <b>{{ f.name }}</b
            ><code>{{ values[f.name] || '（空）' }}</code>
          </div>
          <label v-else
            >{{ f.name }}
            <select v-if="f.type === 'CHOICE'" :aria-label="f.name" v-model="values[f.name]">
              <option v-for="option in f.choices" :key="option" :value="option">{{ option }}</option>
            </select>
            <select v-else-if="f.type === 'BOOLEAN'" :aria-label="f.name" v-model="values[f.name]">
              <option value="true">是 · true</option>
              <option value="false">否 · false</option>
            </select>
            <input
              v-else
              :aria-label="f.name"
              v-model="values[f.name]"
              maxlength="2048"
              autocomplete="off"
            />
          </label>
        </template>
        <p v-if="review" class="warn">
          该任务可能包含发布或下游操作，请确认目标分支、环境和参数。提交后无法从工作台撤回。
        </p>
        <small v-else>请勿填写密码、令牌等敏感信息。Jenkins 可能记录这些参数。</small>
      </template>
      <p v-else>正在读取任务参数…</p>
      <footer>
        <button :disabled="busy" @click="close">取消</button>
        <button v-if="review" :disabled="busy" @click="review = false">返回修改</button>
        <button v-if="review && !error" class="primary" :disabled="busy" @click="submit">
          <Play />{{ busy ? '提交中…' : '确认发起构建' }}
        </button>
        <button v-if="!review && fields && !error" class="primary" @click="review = true">
          核对构建
        </button>
      </footer>
    </div>
  </Modal>
</template>
<style scoped>
.target,
.review {
  display: grid;
  gap: 7px;
  overflow-wrap: anywhere;
}
.target {
  padding: 14px;
  border-radius: 10px;
  background: var(--tint);
}
.target b {
  color: var(--blue);
  font-size: 16px;
}
.review code {
  white-space: pre-wrap;
}
.warn {
  border-left: 3px solid #d89224;
  padding-left: 10px;
  line-height: 1.65;
}
label {
  overflow-wrap: anywhere;
}
</style>
