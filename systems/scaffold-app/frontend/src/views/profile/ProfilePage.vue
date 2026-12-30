<script setup lang="ts">
import AccountRoles from '../../components/account/AccountRoles.vue'
import { profile } from '../../stores/session'
import { context } from '../../stores/workspace'
</script>

<template>
  <section class="panel account" v-if="context">
    <h1>个人信息</h1>
    <AccountRoles />
    <dl>
      <dt>姓名</dt><dd>{{ profile }}</dd>
      <dt>成员 ID</dt><dd>{{ context.memberId }}</dd>
    </dl>
    <h2>当前有效权限（{{ context.permissions.length }}）</h2>
    <ul><li v-for="code in context.permissions" :key="code">{{ code }}</li></ul>
  </section>
</template>

<style scoped>
.account{overflow-wrap:anywhere}
h2{margin-top:2rem;font-size:1rem}
li{line-height:1.9}
</style>
