<script setup lang="ts">
import { ref } from 'vue'
import { useRoute } from 'vue-router'
import { api, type Device } from './api'
import { finish } from './session'
import ConfirmAction from './ConfirmAction.vue'
import ListFooter from './ListFooter.vue'
import { usePage } from './usePage'
const user = useRoute().params.id
const path = (user ? '/admin/users/' + user : '/me') + '/sessions'
const confirm = ref<InstanceType<typeof ConfirmAction>>()
const { rows, busy, error, success, cursor, next, load, page, change } = usePage<Device>(() => path)
async function close(device?: Device) {
  const target = device ? device.deviceLabel + '（' + new Date(device.createdAt).toLocaleString() + '）' : '全部设备'
  if (!await confirm.value?.ask('将退出' + target + '，关联的所有系统授权同时失效。', '撤销会话')) return
  await change(async () => {
    await api(path + (device ? '/' + device.sessionId : ''), 'DELETE')
    if (!user && (!device || device.current)) finish('当前设备已退出。', true)
  })
}
</script>
<template>
  <div class="actions"><h1>{{ user ? '员工登录设备' : '我的登录设备' }}</h1>
    <button :disabled="busy || !rows.length" @click="close()">退出全部设备</button></div>
  <RouterLink v-if="user" to="/admin/users">返回员工账号</RouterLink>
  <section class="sheet">
    <table>
      <thead><tr><th>设备</th><th>登录时间</th><th>最近活动</th><th>操作</th></tr></thead>
      <tbody><tr v-for="row in rows" :key="row.sessionId">
        <td data-label="设备">{{ row.deviceLabel }} {{ row.current ? '· 当前设备' : '' }}</td>
        <td data-label="登录时间">{{ new Date(row.createdAt).toLocaleString() }}</td>
        <td data-label="最近活动">{{ new Date(row.lastSeenAt).toLocaleString() }}</td>
        <td><button :disabled="busy" @click="close(row)">退出此设备</button></td>
      </tr></tbody>
    </table>
    <ListFooter v-bind="{ busy, error, success, cursor, next, empty: !rows.length }" @page="page" @reload="load()" />
  </section>
  <ConfirmAction ref="confirm" />
</template>
