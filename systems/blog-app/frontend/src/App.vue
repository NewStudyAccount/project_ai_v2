<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElSkeleton } from 'element-plus'
import { defaultStorage } from './stores/oss/storage'
import { accessDenied, complete, ended, login, logout, profile, restoring } from './stores/session'
import { context, tabs, allowed, emptyMessage, navigation, notice } from './stores/workspace'
import { flatten } from './utils/system/menu'
import type { Node } from './types/system/menu'
import { pages, pathFor, type Key } from './router/pages'
import { refresh } from './api/client'

const route=useRoute(), router=useRouter()
const drawer=ref(false), signingOut=ref(false)
const active=computed(()=>pages.find(p=>p.key===route.name || p.path===route.path))
const tabHidden=new Set<string>(['blogPostNew','blogPostEdit','blogPostReader'])
const denied=computed(()=>route.path!=='/' && (!active.value || !allowed(active.value.key)))
const first=computed(()=>pathFor(navigation.value[0]?.routeKey))
const policyKey=computed(()=>[context.value?.memberId,context.value?.roles.join(),context.value?.permissions.join()].join('|'))

async function enter() {
  restoring.value=true
  try {
    if (location.pathname!=='/oauth/callback') {
      await login()
      // location.assign 返回时页面仍可能可见，保留工作台直到授权跳转。
      return
    }
    const params=new URLSearchParams(location.search)
    history.replaceState(null,'','/')
    const target=await complete(params)
    await router.replace(target)
    await refresh()
  } catch (error) {
    ended.value=error instanceof Error?error.message:'认证暂时不可用'
  }
  restoring.value=false
}
function focus() { if (context.value) void refresh() }
function close(key:Key) {
  tabs.value=tabs.value.filter(t=>t!==key)
  if (key===active.value?.key) void router.push(pathFor(tabs.value.at(-1)))
}
async function leave(all:boolean) {
  if (signingOut.value) return
  signingOut.value=true
  try { await logout(all) } finally { signingOut.value=false }
}
watch([active,context],()=>{
  if (!context.value) return
  if (route.path==='/' && first.value!=='/') void router.replace(first.value)
  const key=active.value?.key
  if (key && !tabHidden.has(key) && allowed(key) && !tabs.value.includes(key)) tabs.value.push(key)
})
watch(()=>route.path,()=>{drawer.value=false;focus()})
onMounted(()=>{window.addEventListener('focus',focus);void enter()})
onUnmounted(()=>window.removeEventListener('focus',focus))
const inGroup=(group:Node,id:string)=>flatten(group.children).some(n=>n.id===id)
const icons:Record<string,string>={
  ossFile:'M3 6a2 2 0 0 1 2-2h5l2 3h7a2 2 0 0 1 2 2v9a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2zM3 10h18',
  ossStorage:'M3 6a9 3.5 0 1 0 18 0 9 3.5 0 1 0-18 0M3 6v12a9 3.5 0 0 0 18 0V6M3 12a9 3.5 0 0 0 18 0',
  blogPost:'M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z M14 2v6h6 M8 13h8 M8 17h5 M8 9h2',
  blogCategory:'M22 19a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h5l2 3h9a2 2 0 0 1 2 2z',
  blogTag:'M20.59 13.41l-7.17 7.17a2 2 0 0 1-2.83 0L2 12V2h10l8.59 8.59a2 2 0 0 1 0 2.82z',
  home:'M3 11 12 3 21 11 M5 10V21H19V10 M10 21V14H14V21',
  profile:'M16 7A4 4 0 1 1 8 7A4 4 0 1 1 16 7 M4 21C4 11 20 11 20 21',
  member:'M4 21v-2a6 6 0 0 1 12 0v2 M10 3a4 4 0 1 1 0 8a4 4 0 0 1 0-8 M17 4q5 4 0 7 M18 14q4 1 3 7',
  role:'M12 2 3 6v6q0 6 9 10 9-4 9-10V6z M8 12l3 3 5-6',
  permission:'M10 12a5 5 0 1 1 3 3l-6 6H3v-4z M17 7v1',
  menu:'M4 4h6v6H4z M14 4h6v6h-6z M4 14h6v6H4z M14 14h6v6h-6z',
  dictionary:'M12 6Q7 2 2 4v15q5-2 10 2 5-4 10-2V4q-5-2-10 2v15',
  audit:'M5 3h14v18H5z M9 8h6 M9 12h6 M9 16h3',
}
</script>

<template>
  <div v-if="!restoring && !context" class="entry">
    <section class="sign">
      <img src="/mark.svg" class="brand-icon" alt=""><h1>博客系统</h1>
      <p role="alert">{{ ended || notice || '请登录后继续' }}</p>
      <button v-if="accessDenied" class="primary" :disabled="signingOut" @click="leave(true)">退出并重新登录</button>
      <button v-else class="primary" @click="profile && !ended ? refresh() : enter()">{{ profile && !ended?'重新核验':'统一登录' }}</button>
      <button v-if="accessDenied" @click="enter()">重试统一登录</button>
      <button v-else-if="profile || ended" :disabled="signingOut" @click="leave(true)">退出并切换账号</button>
    </section>
  </div>
  <div v-else class="shell" @keydown.esc="drawer=false">
    <header>
      <button class="hamburger" aria-label="切换导航" :disabled="!context" :aria-expanded="drawer" @click="drawer=!drawer">☰</button>
      <img src="/mark.svg" class="brand-icon" alt=""><strong>博客系统</strong>
      <details v-if="context" class="account">
        <summary>{{ profile }}　⌄</summary>
        <div><small>成员 {{ context.memberId }}</small>
          <button :disabled="signingOut" @click="leave(false)">退出本系统</button>
          <button :disabled="signingOut" @click="leave(true)">退出全部系统 / 切号</button>
        </div>
      </details>
    </header>
    <aside :class="{open:drawer}">
      <nav v-if="context" aria-label="主导航">
        <template v-for="group in context.menus" :key="group.id">
          <h2 v-if="group.nodeType==='DIRECTORY'">{{ group.name }}</h2>
          <RouterLink v-for="item in navigation.filter(n=>n.id===group.id || inGroup(group,n.id))" :key="item.id" :to="pathFor(item.routeKey)">
            <svg viewBox="0 0 24 24" width="19" height="19" fill="none" stroke="currentColor" stroke-width="1.7" aria-hidden="true">
              <path :d="icons[item.icon || ''] || icons[item.routeKey || '']" stroke-linejoin="round" stroke-linecap="round" />
            </svg>{{ item.name }}
          </RouterLink>
        </template>
      </nav>
      <div v-if="active?.key.startsWith('oss') && defaultStorage" class="oss-default">
        当前默认存储<strong>{{defaultStorage.name}}</strong>
      </div>
    </aside>
    <main v-if="!context" aria-busy="true" aria-label="正在加载工作台">
      <div class="tabs"></div>
      <div class="content"><ElSkeleton class="panel" :throttle="200" :rows="5" /></div>
    </main>
    <main v-else>
      <div class="tabs"><span v-for="key in tabs" :key="key" :class="{selected:key===active?.key}">
        <RouterLink :to="pathFor(key)">{{ pages.find(p=>p.key===key)?.title }}</RouterLink>
        <button :aria-label="'关闭'+pages.find(p=>p.key===key)?.title" @click="close(key)">×</button>
      </span></div>
      <div class="content">
        <p v-if="notice" role="alert">{{ notice }} <button @click="refresh()">重试</button></p>
        <div v-if="denied" class="panel"><h1>没有访问权限</h1><RouterLink to="/">返回首页</RouterLink></div>
        <template v-else-if="active">
          <div v-if="!active.key.startsWith('oss') && !active.key.startsWith('blog') && active.key !== 'home'" class="crumb">系统管理　/　{{ active.title }}</div>
          <RouterView :key="policyKey+route.fullPath" />
        </template>
        <section v-else class="panel"><h1>{{ emptyMessage }}</h1><p>{{ profile }} · {{ context.memberId }}</p><button @click="leave(false)">退出本系统</button></section>
      </div>
    </main>
  </div>
</template>
