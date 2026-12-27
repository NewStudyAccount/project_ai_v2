<script setup lang="ts">
import { ended } from './session'
</script>

<template>
  <RouterView v-if="$route.meta.protected && !ended" />
  <main v-else class="entry">
    <svg class="waves" viewBox="0 0 1024 500" preserveAspectRatio="none" aria-hidden="true">
      <path v-for="n in 42" :key="n"
        :d="`M-25 ${158+n*6} C195 ${525-n*5} 345 ${140+n*7} 512 258 S813 ${418-n*10} 1048 ${32+n*6}`" />
    </svg>
    <section class="panel" aria-label="统一认证中心">
      <div class="brand">
        <svg viewBox="0 0 36 36" aria-hidden="true" width="28" height="28">
          <path fill="currentColor" d="M3 30V9L18 0l14 8-7 4-7-4-8 5v13ZM13 35V17l7-4v11l6-3.5V15l7-4v14L16 35Z"/>
        </svg>
        统一认证中心
      </div>
      <template v-if="ended">
        <h1>登录状态</h1><p role="status">{{ ended }}</p>
        <a href="/home">重新进入</a>
      </template>
      <RouterView v-else-if="$route.path !== '/oauth/callback'" :key="$route.fullPath" />
      <p v-else role="status">正在验证身份…</p>
    </section>
  </main>
</template>
