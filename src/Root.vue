<script setup lang="ts">
import { ref, onMounted } from 'vue'
import { ArrowRight, LockKeyhole } from '@lucide/vue'
import { api, ApiError, session, refreshSession, serverMode } from './api'
import { prepareWorkspace } from './store'
import App from './App.vue'

const pending = ref(serverMode)
const ready = ref(!serverMode)
const error = ref('')
const name = ref('')
const password = ref('')
const authenticated = ref(false)
async function load(login = false) {
  pending.value = true
  error.value = ''
  try {
    await refreshSession()
    if (login && !session.username) {
      await api('login', 'POST', new URLSearchParams({ username: name.value, password: password.value }))
      await refreshSession()
    }
    authenticated.value = !!session.username
    if (authenticated.value) {
      await prepareWorkspace()
      ready.value = true
    }
  } catch (e) {
    error.value =
      e instanceof ApiError && e.status === 401 && login ? '账号或密码错误' : (e as Error).message
  } finally {
    password.value = ''
    pending.value = false
  }
}
onMounted(() => {
  if (serverMode) load()
})
</script>
<template>
  <App v-if="ready" />
  <main v-else class="signin">
    <form class="panel stack" @submit.prevent="load(!authenticated)">
      <div class="brand"><img src="/deck.svg" alt="" />DevDeck</div>
      <h2><LockKeyhole />登录个人工作台</h2>
      <template v-if="!authenticated">
        <label>账号<input required autocomplete="username" v-model.trim="name" maxlength="64" /></label>
        <label
          >密码<input required type="password" autocomplete="current-password" v-model="password"
        /></label>
      </template>
      <p v-if="error" role="alert" class="red">{{ error }}</p>
      <button class="primary" :disabled="pending">
        {{ pending ? '正在连接…' : authenticated ? '重新加载' : '登录' }}<ArrowRight />
      </button>
    </form>
  </main>
</template>
<style scoped>
.signin {
  min-height: 100dvh;
  display: grid;
  place-items: center;
  background: radial-gradient(ellipse at top, var(--sky), transparent 72%);
}
.signin form {
  width: min(410px, 100%);
  padding: 32px;
  box-shadow: 0 16px 60px #35518312;
}
.signin .brand {
  min-height: 40px;
  padding: 0;
}
.signin .primary {
  min-height: 44px;
}
</style>
