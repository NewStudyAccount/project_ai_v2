<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { api, message, type Me } from './api'
import { finish, signedIn, subject } from './session'
import PersonalPage from './PersonalPage.vue'
import UsersPage from './UsersPage.vue'
import DevicesPage from './DevicesPage.vue'
import AccessPage from './AccessPage.vue'
import IntegrationsPage from './IntegrationsPage.vue'
import AuditPage from './AuditPage.vue'

const route = useRoute()
const me = ref<Me>()
const error = ref('')
const loading = ref(false)
const admin = computed(() => route.path.startsWith('/admin/'))
const nav = [
  ['/admin/users', '员工账号'], ['/admin/systems', '接入系统'],
  ['/admin/clients', '客户端'], ['/admin/audit', '审计记录'],
] as const
const index = computed(() => nav.findIndex(item => route.path.startsWith(item[0])))
let version = 0
async function load() {
  if (!signedIn()) return
  const request = ++version
  loading.value = true
  error.value = ''
  try {
    const result = await api<Me>('/me')
    if (request !== version) return
    if (result.user.id !== subject()) return finish('身份不一致，请重新登录。')
    me.value = result
  } catch (e) {
    if (request === version) error.value = message(e)
  } finally {
    if (request === version) loading.value = false
  }
}
watch(() => route.path, load, { immediate: true })
</script>

<template>
  <div class="workspace" :class="{ admin }">
    <header>
      <RouterLink to="/home" class="logo"><span aria-hidden="true">◇</span>统一认证中心</RouterLink>
      <nav aria-label="个人导航">
        <RouterLink v-if="me?.user.isAdmin" to="/admin/users">管理</RouterLink>
        <RouterLink to="/me/sessions">设备</RouterLink>
        <RouterLink class="identity" to="/me">{{ me?.user.displayName || '我的资料' }}</RouterLink>
        <RouterLink to="/sign-out">退出</RouterLink>
      </nav>
    </header>
    <aside v-if="admin && me?.user.isAdmin">
      <nav aria-label="管理导航" :style="{ '--index': index }">
        <RouterLink v-for="item in nav" :key="item[0]" :to="item[0]" :class="{ selected: route.path.startsWith(item[0]) }">
          {{ item[1] }}
        </RouterLink>
      </nav>
    </aside>
    <main :key="route.path" class="content">
      <section v-if="error" class="sheet"><p role="alert">{{ error }}</p><button @click="load">重试</button></section>
      <p v-else-if="loading || !me" class="skeleton" role="status">加载中…</p>
      <section v-else-if="admin && !me.user.isAdmin" class="sheet">
        <h1>无管理权限</h1><RouterLink to="/home">返回工作台</RouterLink>
      </section>
      <template v-else-if="route.path === '/home'">
        <h1>我的工作台</h1>
        <div v-if="me.systems.length" class="entries">
          <a v-for="site in me.systems" :key="site.systemKey" :href="site.entryUrl.startsWith('http://') ? site.entryUrl : undefined" rel="noreferrer">
            <div>{{ site.name }}<small>{{site.role==='ADMIN'?'系统管理员':site.implicit?'初始角色 · 默认准入':'初始角色'}}</small></div><span aria-hidden="true">↗</span>
          </a>
        </div>
        <section v-else class="sheet">
          <h2>暂无可进入的系统</h2>
          <p>暂无可进入的系统，请联系管理员开通。</p>
        </section>
        <div class="actions"><RouterLink to="/me">个人资料与密码</RouterLink><RouterLink to="/me/sessions">登录设备</RouterLink></div>
      </template>
      <PersonalPage v-else-if="route.path === '/me'" :user="me.user" @updated="load" />
      <DevicesPage v-else-if="route.path.endsWith('/sessions')" />
      <AccessPage v-else-if="route.path.endsWith('/access')" />
      <UsersPage v-else-if="route.path === '/admin/users'" />
      <AuditPage v-else-if="route.path === '/admin/audit'" />
      <IntegrationsPage v-else :clients="route.path === '/admin/clients'" />
    </main>
  </div>
</template>
