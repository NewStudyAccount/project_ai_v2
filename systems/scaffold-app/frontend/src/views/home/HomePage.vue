<script setup lang="ts">
import { computed } from 'vue'
import { profile } from '../../stores/session'
import { context, hasRole, navigation } from '../../stores/workspace'
import { pages, pathFor, type Page } from '../../router/pages'
import { words } from '../../utils/format'

defineProps<{page:Page}>()
const extra=computed(()=>context.value?.roles.filter(code=>!['DEFAULT','ADMIN'].includes(code)) ?? [])
const title=(key?:string)=>pages.find(p=>p.key===key)?.help
</script>

<template>
  <section class="panel account" v-if="context">
    <h1>{{page.key==='profile'?'个人信息':'你好，'+profile}}</h1>
    <p>系统角色　<strong>{{hasRole('ADMIN')?words.ADMIN:words.DEFAULT}}</strong> · 由认证中心授予</p>
    <p>附加角色　{{extra.join('、') || '无'}}</p>
    <template v-if="page.key==='profile'">
      <dl>
        <dt>姓名</dt><dd>{{profile}}</dd>
        <dt>成员 ID</dt><dd>{{context.memberId}}</dd>
      </dl>
      <h2>当前有效权限（{{context.permissions.length}}）</h2>
      <ul><li v-for="code in context.permissions" :key="code">{{code}}</li></ul>
    </template>
    <template v-else>
      <h2>可用功能</h2>
      <div class="links">
        <RouterLink v-for="item in navigation.filter(n=>n.routeKey!=='home')" :key="item.id" :to="pathFor(item.routeKey)">
          <strong>{{ item.name }}　→</strong><small>{{title(item.routeKey)}}</small>
        </RouterLink>
      </div>
    </template>
  </section>
</template>

<style scoped>
.account{overflow-wrap:anywhere}
h2{margin-top:2rem;font-size:1rem}
.links{display:grid;grid-template-columns:repeat(auto-fit,minmax(min(100%,16rem),1fr));gap:1rem}
.links a{display:grid;gap:.6rem;padding:1rem;border:1px solid #c9d9e4;border-radius:8px;color:#125d72;text-decoration:none}
.links a:hover,.links a:focus-visible{background:#edf8fa}
small{color:#455565}
li{line-height:1.9}
</style>
