<script setup lang="ts">
defineProps<{total:number;page:number;next:boolean;busy:boolean}>()
defineEmits<{change:[number]}>()
</script>
<template>
  <footer class="oss-pager">
    <small>共 {{total}} 条　每页 8 条</small>
    <div class="actions">
      <button :disabled="page===1||busy" @click="$emit('change',page-1)">上一页</button>
      <strong aria-current="page">{{page}}</strong>
      <button :disabled="!next||busy" @click="$emit('change',page+1)">下一页</button>
    </div>
  </footer>
</template>
