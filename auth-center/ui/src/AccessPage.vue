<script setup lang="ts">
import { ref, onMounted } from 'vue'
import { useRoute } from 'vue-router'
import { api, ApiError, message, type Grant, type User } from './api'
import GrantEditor from './GrantEditor.vue'
import ConfirmAction from './ConfirmAction.vue'
const base = '/admin/users/' + useRoute().params.id
const user = ref<User>()
const grants = ref<Grant[]>([])
const confirm = ref<InstanceType<typeof ConfirmAction>>()
const busy = ref(false)
const error = ref('')
async function refresh() {
  user.value = await api<User>(base)
  grants.value = await api<Grant[]>(base + '/access')
}
async function load(change?: Grant, role?: Grant['role']) {
  if (busy.value) return
  if (change && (change.granted || role === 'ADMIN') && !await confirm.value?.ask(
    `${user.value?.username} 在「${change.system.name}」将${role === 'ADMIN' ? '拥有全部权限' : role ? '降为初始角色' : '失去访问权限'}，原有授权立即失效。`, '变更系统授权')) return
  busy.value = true
  error.value = ''
  try {
    if (change) await api(base + '/access/' + change.system.systemKey, 'PUT',
      { version: change.version, role })
    await refresh()
  } catch (e) {
    error.value = message(e)
    if (e instanceof ApiError && e.status === 409) {
      await refresh().catch(() => undefined)
    } else if (!change) {
      grants.value = []
    }
  } finally { busy.value = false }
}
onMounted(() => load())
</script>
<template>
  <h1>{{ user?.displayName }} · 系统授权</h1>
  <RouterLink to="/admin/users">返回员工账号</RouterLink>
  <section class="sheet">
    <p>初始角色由目标系统配置。系统管理员拥有该系统全部权限。</p>
    <p v-if="error" role="alert">{{ error }}</p>
    <p v-if="busy" role="status">正在更新…</p>
    <p v-else-if="!grants.length && !error">尚未登记系统。</p>
    <GrantEditor v-for="g in grants" :key="g.system.systemKey" :grant="g" :protected-account="!!user?.isAdmin"
      :disabled="busy || user?.status === 'DISABLED'" @save="load" />
    <div><button :disabled="busy" @click="load()">刷新</button></div>
  </section>
  <ConfirmAction ref="confirm" />
</template>
