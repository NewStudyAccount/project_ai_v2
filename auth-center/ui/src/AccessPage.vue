<script setup lang="ts">
import { ref, onMounted } from 'vue'
import { useRoute } from 'vue-router'
import { api, ApiError, message, type Grant, type User } from './api'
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
async function load(change?: Grant) {
  if (busy.value) return
  if (change?.granted && !await confirm.value?.ask('撤销 ' + user.value?.username + ' 对“' + change.system.name +
      '”的准入后，已有授权立即失效。', '撤销准入')) return
  busy.value = true
  error.value = ''
  try {
    if (change) await api(base + '/access/' + change.system.systemKey, 'PUT',
      { version: change.version, granted: !change.granted })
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
  <h1>{{ user?.displayName }} · 系统准入</h1>
  <RouterLink to="/admin/users">返回员工账号</RouterLink>
  <section class="sheet">
    <p>系统准入仅控制是否允许进入对应系统，不授予任何业务角色、菜单或数据权限。</p>
    <p v-if="error" role="alert">{{ error }}</p>
    <p v-if="busy" role="status">正在更新…</p>
    <p v-else-if="!grants.length && !error">尚未登记系统。</p>
    <table v-if="grants.length">
      <thead><tr><th>系统</th><th>准入</th><th>操作</th></tr></thead>
      <tbody><tr v-for="g in grants" :key="g.system.systemKey">
        <td data-label="系统">{{ g.system.name }} {{ g.system.status === 'DISABLED' ? '（停用）' : '' }}</td>
        <td data-label="准入">{{ g.granted ? '已授予' : '未授予' }}</td>
        <td><button :disabled="busy || user?.isAdmin || user?.status === 'DISABLED'" @click="load(g)">
          {{ g.granted ? '撤销准入' : '授予准入' }}</button></td>
      </tr></tbody>
    </table>
    <div><button :disabled="busy" @click="load()">刷新</button></div>
  </section>
  <ConfirmAction ref="confirm" />
</template>
