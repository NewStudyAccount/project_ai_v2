<script setup lang="ts">
import { ref, watch } from 'vue'
import { api, message, ApiError, PASSWORD_HINT, PASSWORD_MIN, PASSWORD_MAX, passwordLengthError, type User } from './api'
import { finish } from './session'
import ConfirmAction from './ConfirmAction.vue'

const props = defineProps<{ user: User }>()
const emit = defineEmits<{ updated: [] }>()
const draft = ref({ ...props.user })
const current = ref('')
const next = ref('')
const confirmPwd = ref('')
const nextInput = ref<HTMLInputElement>()
const passwordError = ref('')
const busy = ref(false)
const error = ref('')
const confirm = ref<InstanceType<typeof ConfirmAction>>()
const conflict = ref(false)
const saved = ref('')

watch(() => props.user, latest => {
  draft.value = { ...latest }
  conflict.value = false
  error.value = ''
})

async function save(password: boolean) {
  if (busy.value) return
  if (password) {
    passwordError.value = passwordLengthError(next.value)
    if (!passwordError.value && confirmPwd.value && next.value !== confirmPwd.value) {
      passwordError.value = '两次输入的新密码不一致。'
    }
    if (passwordError.value) {
      nextInput.value?.focus()
      return
    }
    if (!await confirm.value?.ask('修改后所有设备和系统均需重新登录。', '修改密码')) return
  }
  busy.value = true
  saved.value = error.value = passwordError.value = ''
  try {
    if (password) {
      await api('/me/password', 'PUT', { currentPassword: current.value, newPassword: next.value })
      finish('密码已更新，所有设备已退出。', true)
    } else {
      const { displayName, email, phone, avatarUrl, version } = draft.value
      draft.value = await api<User>('/me', 'PATCH', {
        displayName: displayName.trim(),
        email: email || null,
        phone: phone || null,
        avatarUrl: avatarUrl || null,
        version,
      })
      saved.value = '资料已保存。'
      emit('updated')
    }
  } catch (e) {
    error.value = message(e)
    conflict.value = e instanceof ApiError && e.status === 409
  } finally {
    if (password) current.value = next.value = confirmPwd.value = ''
    busy.value = false
  }
}
</script>

<template>
  <h1>个人资料与密码</h1>
  <form class="sheet narrow" @submit.prevent="save(false)">
    <h2>{{ user.username }}<small class="mono">ID {{ user.id }} · v{{ user.version }}</small></h2>
    <label>展示名<input v-model.trim="draft.displayName" required maxlength="100" pattern=".*\S.*"></label>
    <label>邮箱<input v-model.trim="draft.email" type="email" maxlength="254"></label>
    <label>电话<input v-model.trim="draft.phone" type="tel" maxlength="32"></label>
    <label>头像地址<input v-model.trim="draft.avatarUrl" type="url" pattern="https://.*" maxlength="512"></label>
    <div class="actions">
      <button class="primary" :disabled="busy || conflict">{{ busy ? '保存中…' : '保存资料' }}</button>
      <button v-if="conflict" type="button" @click="emit('updated')">读取最新资料</button>
      <RouterLink to="/home">返回工作台</RouterLink>
    </div>
    <p role="status">{{ saved }}</p>
  </form>
  <p v-if="error" role="alert">{{ error }}</p>
  <form class="sheet narrow" novalidate @submit.prevent="save(true)">
    <h2>修改密码</h2>
    <label>当前密码<input v-model="current" type="password" autocomplete="current-password" required></label>
    <label>新密码（{{ PASSWORD_MIN }} 至 {{ PASSWORD_MAX }} 个字符）
      <input ref="nextInput" v-model="next" type="password" autocomplete="new-password"
        required :aria-invalid="!!passwordError" aria-describedby="me-password-hint" @input="passwordError = ''">
    </label>
    <label>确认新密码
      <input v-model="confirmPwd" type="password" autocomplete="new-password" @input="passwordError = ''">
    </label>
    <p id="me-password-hint" :role="passwordError ? 'alert' : undefined">{{ passwordError || PASSWORD_HINT }}</p>
    <div><button class="primary" :disabled="busy">{{ busy ? '提交中…' : '修改密码' }}</button></div>
  </form>
  <ConfirmAction ref="confirm" />
</template>
