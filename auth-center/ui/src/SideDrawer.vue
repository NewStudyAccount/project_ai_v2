<script setup lang="ts">
import { nextTick, onMounted, ref, watch } from 'vue'

const props = defineProps<{ open: boolean; title: string }>()
const emit = defineEmits<{ close: [] }>()
const dialog = ref<HTMLDialogElement>()
let trigger: HTMLElement | null = null
const FOCUSABLE = 'input:not(:disabled), select:not(:disabled), textarea:not(:disabled), button:not(:disabled), a[href], [tabindex]:not([tabindex="-1"])'

async function sync(shown: boolean) {
  if (shown) {
    trigger = document.activeElement instanceof HTMLElement ? document.activeElement : null
    if (!dialog.value?.open) dialog.value?.showModal()
    await nextTick()
    dialog.value?.querySelector<HTMLElement>(FOCUSABLE)?.focus()
  } else {
    if (dialog.value?.open) dialog.value?.close()
    trigger?.focus()
    trigger = null
  }
}

function trapFocus(event: KeyboardEvent) {
  if (event.key !== 'Tab' || !dialog.value) return
  const nodes = Array.from(dialog.value.querySelectorAll<HTMLElement>(FOCUSABLE))
  const first = nodes[0]
  const last = nodes[nodes.length - 1]
  if (!first || !last) return
  if (event.shiftKey && document.activeElement === first) {
    event.preventDefault()
    last.focus()
  } else if (!event.shiftKey && document.activeElement === last) {
    event.preventDefault()
    first.focus()
  }
}

onMounted(() => { if (props.open) void sync(true) })
watch(() => props.open, shown => { void sync(shown) })
</script>

<template>
  <dialog ref="dialog" class="drawer" :aria-label="title" @cancel.prevent="emit('close')" @keydown="trapFocus">
    <div class="drawer-head">
      <h2>{{ title }}</h2>
      <button type="button" class="icon-btn" aria-label="关闭抽屉" @click="emit('close')">✕</button>
    </div>
    <div class="drawer-body"><slot /></div>
    <div v-if="$slots.footer" class="drawer-foot"><slot name="footer" /></div>
  </dialog>
</template>
