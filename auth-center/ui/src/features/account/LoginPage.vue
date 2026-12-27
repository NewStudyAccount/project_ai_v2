<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'
import { AccountRequestError, getLoginToken } from './api'

const route = useRoute()
const previous = document.querySelector<HTMLMetaElement>('meta[name="login-error"]')
const username = ref(previous?.dataset.username ?? '')
const failure = ref(previous?.content)
const csrf = ref('')
const busy = ref(false)
const error = ref('')
const flow = route.query.flowId ?? (previous?.dataset.flow || undefined)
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
  failure.value = undefined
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
  // Chrome 在 no-referrer 下将原生表单的 Origin 置为 null，登录页仅允许同源引用。
  document.querySelector<HTMLMetaElement>('meta[name="referrer"]')?.setAttribute('content', 'same-origin')
  void prepare()
  window.addEventListener('pageshow', restore)
})
onBeforeUnmount(() => {
  document.querySelector<HTMLMetaElement>('meta[name="referrer"]')?.setAttribute('content', 'no-referrer')
  window.removeEventListener('pageshow', restore)
})
</script>

<template>
  <h1>员工登录</h1>
  <p v-if="invalidFlow" role="alert">登录请求无效，请从原系统重新进入。</p>
  <form v-else action="/login" method="post" @submit="submit">
    <input type="hidden" name="_csrf" :value="csrf">
    <input v-if="typeof flow === 'string'" type="hidden" name="flowId" :value="flow">
    <label>账号<input v-model.trim="username" required pattern=".*\S.*" name="username" autocomplete="username" placeholder="请输入账号"></label>
    <label>密码<input required type="password" name="password" autocomplete="current-password" placeholder="请输入密码"></label>
    <p v-if="error || failure" role="alert">{{ error || failure }}</p>
    <button v-if="error" type="button" @click="prepare">重试</button>
    <button v-else type="submit" :disabled="busy || !csrf">{{ busy ? (csrf ? '登录中…' : '准备中…') : '登录' }}</button>
  </form>
  <p style="text-align:center;color:var(--ui-muted);font-size:13px">如忘记密码或无账号，请联系认证中心管理员处理。</p>
</template>
