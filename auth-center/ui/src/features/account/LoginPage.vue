<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'
import { AccountRequestError, getLoginToken } from './api'

const route = useRoute()
const username = ref('')
const csrf = ref('')
const busy = ref(false)
const error = ref('')
const flow = route.query.flowId
const invalidFlow = flow !== undefined && (typeof flow !== 'string' || !flow || flow.length > 128)

async function prepare() {
  if (busy.value || invalidFlow) return
  busy.value = true
  csrf.value = ''
  error.value = ''
  try {
    csrf.value = await getLoginToken()
  } catch (reason) {
    error.value = reason instanceof AccountRequestError ? reason.message : '无法准备登录，请重试。'
  } finally {
    busy.value = false
  }
}

// 保留原生同源表单跳转，交由中心恢复服务端保存的授权请求。
function submit(event: Event) {
  if (busy.value || !csrf.value || !username.value.trim() || invalidFlow) {
    event.preventDefault()
    return
  }
  busy.value = true
}

function restore(event: PageTransitionEvent) {
  if (!event.persisted) return
  busy.value = false
  void prepare()
}
onMounted(() => {
  void prepare()
  window.addEventListener('pageshow', restore)
})
onBeforeUnmount(() => window.removeEventListener('pageshow', restore))
</script>

<template>
  <h1>员工登录</h1>
  <p v-if="invalidFlow" role="alert">登录请求无效，请从原系统重新进入。</p>
  <form v-else action="/login" method="post" @submit="submit">
    <input type="hidden" name="_csrf" :value="csrf">
    <input v-if="typeof flow === 'string'" type="hidden" name="flowId" :value="flow">
    <label>账号<input v-model.trim="username" required pattern=".*\S.*" name="username" autocomplete="username" placeholder="请输入账号"></label>
    <label>密码<input required type="password" name="password" autocomplete="current-password" placeholder="请输入密码"></label>
    <p v-if="error" role="alert">{{ error }}</p>
    <button v-if="error" type="button" @click="prepare">重试</button>
    <button v-else type="submit" :disabled="busy || !csrf">{{ busy ? (csrf ? '登录中…' : '准备中…') : '登录' }}</button>
  </form>
  <RouterLink to="/activate">激活账号或重置密码</RouterLink>
</template>
