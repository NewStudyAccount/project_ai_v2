<script setup lang="ts">
defineProps<{ busy: boolean; empty: boolean; error: string; success: string; cursor: string; next: string }>()
defineEmits<{ page: [forward: boolean]; reload: [] }>()
</script>
<template>
  <p v-if="error" role="alert">{{ error }}</p>
  <p v-if="busy" role="status" :class="{ skeleton: empty }">正在读取最新状态…</p>
  <p v-else-if="success" role="status">{{ success }}</p>
  <p v-else-if="empty && !error">没有符合条件的记录。</p>
  <div class="actions">
    <button :disabled="busy" @click="$emit('reload')">刷新</button>
    <button v-if="cursor" :disabled="busy" @click="$emit('page', false)">上一页</button>
    <button v-if="next" :disabled="busy" @click="$emit('page', true)">下一页</button>
  </div>
</template>
