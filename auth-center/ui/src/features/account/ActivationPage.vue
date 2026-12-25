<script setup lang="ts">
import { onBeforeUnmount, reactive, ref } from 'vue'
import { AccountRequestError, activateAccount } from './api'

const fields = reactive({ username: '', code: '', newPassword: '' })
const busy = ref(false)
const activated = ref(false)
const error = ref('')
const passwordError = ref('')
const passwordInput = ref<HTMLInputElement>()
const remaining = ref(0)
let timer: number | undefined

function waitForRetry(seconds: number) {
  const until = Date.now() + seconds * 1000
  remaining.value = seconds
  timer = window.setInterval(() => {
    remaining.value = Math.max(0, Math.ceil((until - Date.now()) / 1000))
    if (!remaining.value) window.clearInterval(timer)
  }, 1000)
}
onBeforeUnmount(() => window.clearInterval(timer))

async function submit() {
  if (busy.value || remaining.value || activated.value) return
  error.value = ''
  const length = Array.from(fields.newPassword).length
  if (length < 15 || length > 128) {
    passwordError.value = '新密码需要 15 至 128 个字符。'
    passwordInput.value?.focus()
    return
  }
  busy.value = true
  try {
    await activateAccount({ ...fields })
    activated.value = true
  } catch (reason) {
    error.value = reason instanceof AccountRequestError ? reason.message : '设置失败，请稍后重试。'
    if (reason instanceof AccountRequestError && reason.retryAfter) waitForRetry(reason.retryAfter)
  } finally {
    fields.code = ''
    fields.newPassword = ''
    busy.value = false
  }
}
</script>

<template>
  <h1>激活账号或重置密码</h1>
  <p v-if="activated" role="status">密码已设置，请重新登录。</p>
  <form v-else @submit.prevent="submit">
    <label>账号<input v-model.trim="fields.username" autocomplete="username" required pattern=".*\S.*" :readonly="busy"></label>
    <label>一次性码<input v-model.trim="fields.code" autocomplete="one-time-code" required pattern=".*\S.*" :readonly="busy"></label>
    <label>新密码
      <input ref="passwordInput" v-model="fields.newPassword" autocomplete="new-password" required
        type="password" :readonly="busy" :aria-invalid="!!passwordError" aria-describedby="password-hint" @input="passwordError = ''">
    </label>
    <p id="password-hint" :class="{ invalid: passwordError }">{{ passwordError || '请输入 15 至 128 个字符，允许空格和粘贴。' }}</p>
    <p v-if="error" role="alert">{{ error }}</p>
    <button type="submit" :disabled="busy || remaining > 0">
      {{ busy ? '设置中…' : remaining ? remaining + ' 秒后可重试' : '设置密码' }}
    </button>
  </form>
  <RouterLink to="/login">返回登录</RouterLink>
</template>
