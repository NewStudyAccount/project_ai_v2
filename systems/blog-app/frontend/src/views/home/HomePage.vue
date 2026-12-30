<script setup lang="ts">
import AccountRoles from '../../components/account/AccountRoles.vue'
import { pages, pathFor } from '../../router/pages'
import { profile } from '../../stores/session'
import { context, navigation } from '../../stores/workspace'

const title = (key?: string) => pages.find(p => p.key === key)?.help
</script>

<template>
  <section class="panel account" v-if="context">
    <h1>你好，{{ profile }}</h1>
    <AccountRoles />
    <h2>可用功能</h2>
    <div class="links">
      <RouterLink v-for="item in navigation.filter(n => n.routeKey !== 'home')" :key="item.id" :to="pathFor(item.routeKey)">
        <strong>{{ item.name }}　→</strong><small>{{ title(item.routeKey) }}</small>
      </RouterLink>
    </div>
  </section>
</template>

<style scoped>
.account{overflow-wrap:anywhere}
h2{margin-top:2rem;font-size:1rem}
.links{display:grid;grid-template-columns:repeat(auto-fit,minmax(min(100%,16rem),1fr));gap:1rem}
.links a{display:grid;gap:.6rem;padding:1rem;border:1px solid #c9d9e4;border-radius:8px;color:#125d72;text-decoration:none}
.links a:hover,.links a:focus-visible{background:#edf8fa}
small{color:#455565}
</style>
