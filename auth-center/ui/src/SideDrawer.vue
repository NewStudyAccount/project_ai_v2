<script setup lang="ts">
import { nextTick, ref, watch } from 'vue'

const props = defineProps<{ open: boolean; title: string }>()
const emit = defineEmits<{ close: [] }>()
const dialog = ref<HTMLDialogElement>()
let trigger: HTMLElement | null = null

watch(() => props.open, async shown => {
  if (shown) {
    trigger = document.activeElement instanceof HTMLElement ? document.activeElement : null
    if (!dialog.value?.open) dialog.value?.showModal()
    await nextTick()
    const first = dialog.value?.querySelector<HTMLElement>('input:not(:disabled), select:not(:disabled), textarea:not(:disabled), button')
    first?.focus()
  } else {
    if (dialog.value?.open) dialog.value?.close()
    trigger?.focus()
    trigger = null
  }
}, { immediate: true })
</script>

<template>
  <dialog ref="dialog" class="drawer" :aria-label="title" @cancel.prevent="emit('close')">
    <div class="drawer-head">
      <h2>{{ title }}</h2>
      <button type="button" class="icon-btn" aria-label="关闭抽屉" @click="emit('close')">✕</button>
    </div>
    <div class="drawer-body"><slot /></div>
    <div v-if="$slots.footer" class="drawer-foot"><slot name="footer" /></div>
  </dialog>
</template>
