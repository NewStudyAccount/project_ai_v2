<script setup lang="ts">
import { ref } from 'vue'
import { clearLocal, signOut } from './session'
const busy = ref(false)
const error = ref('')
async function confirmExit() {
  if (busy.value) return
  busy.value = true
  error.value = ''
  try { await signOut() }
  catch {
    clearLocal()
    error.value = '退出未确认，本地登录令牌已清除。请检查网络后重试全局退出。'
  }
  finally { busy.value = false }
}
</script>

<template>
  <h1>退出当前浏览器？</h1>
  <p>此浏览器中所有接入系统的登录都会失效，其他设备不受影响。</p>
  <p v-if="error" role="alert">{{ error }}</p>
  <RouterLink to="/home" autofocus>取消并返回工作台</RouterLink>
  <button class="danger" :disabled="busy" @click="confirmExit">{{ busy ? '正在退出…' : '确认退出' }}</button>
</template>
