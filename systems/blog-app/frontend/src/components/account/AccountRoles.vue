<script setup lang="ts">
import { computed } from 'vue'
import { context, hasRole } from '../../stores/workspace'
import { words } from '../../utils/system/display'

const extra = computed(() => context.value?.roles.filter(code => !['DEFAULT', 'ADMIN'].includes(code)) ?? [])
</script>

<template>
  <p>系统角色　<strong>{{ hasRole('ADMIN') ? words.ADMIN : words.DEFAULT }}</strong> · 由认证中心授予</p>
  <p>附加角色　{{ extra.join('、') || '无' }}</p>
</template>
