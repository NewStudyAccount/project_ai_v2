<script setup lang="ts">
import type { Option } from '../../types/system/dictionary'
defineProps<{option?:Option; value?:string; showState?:boolean}>()
</script>
<template>
  <span class="dict-tag badge" :class="option?.color">{{ option?.label ?? value ?? '—' }}</span>
  <small v-if="showState && value && !option"> 未匹配</small>
  <small v-else-if="showState && option && !option.enabled"> 已停用</small>
</template>
<style scoped>
.dict-tag{display:inline-block;max-width:100%;overflow-wrap:anywhere;white-space:normal}
.blue{color:var(--ui-info);background:var(--ui-info-bg)}
.green{color:var(--ui-success);background:var(--ui-success-bg)}
.red{color:var(--ui-danger);background:var(--ui-danger-bg)}
.amber{color:var(--ui-warning);background:var(--ui-warning-bg)}
.violet{color:var(--ui-selected);background:var(--ui-selected-bg)}
</style>
