<script setup lang="ts">
import { nextTick, ref } from 'vue'

const dialog = ref<HTMLDialogElement>()
const cancelBtn = ref<HTMLButtonElement>()
const confirmBtn = ref<HTMLButtonElement>()
const text = ref('')
const action = ref('')
const isDanger = ref(true)
let resolve: ((confirmed: boolean) => void) | undefined
let trigger: HTMLElement | null = null

async function ask(description: string, label: string, danger = true) {
  if (resolve) return Promise.resolve(false)
  trigger = document.activeElement instanceof HTMLElement ? document.activeElement : null
  text.value = description
  action.value = label
  isDanger.value = danger
  dialog.value?.showModal()
  await nextTick()
  ;(danger ? cancelBtn.value : confirmBtn.value)?.focus()
  return new Promise<boolean>(done => { resolve = done })
}

function close(result: boolean) {
  dialog.value?.close()
  resolve?.(result)
  resolve = undefined
  trigger?.focus()
  trigger = null
}

function trapFocus(event: KeyboardEvent) {
  if (event.key !== 'Tab') return
  const first = cancelBtn.value
  const last = confirmBtn.value
  if (!first || !last) return
  if (event.shiftKey && document.activeElement === first) {
    event.preventDefault()
    last.focus()
  } else if (!event.shiftKey && document.activeElement === last) {
    event.preventDefault()
    first.focus()
  }
}

defineExpose({ ask })
</script>

<template>
  <dialog ref="dialog" aria-labelledby="confirm-title" @cancel.prevent="close(false)" @keydown="trapFocus">
    <h2 id="confirm-title">确认{{ action }}</h2>
    <p>{{ text }}</p>
    <div class="actions end">
      <button ref="cancelBtn" type="button" autofocus @click="close(false)">取消</button>
      <button ref="confirmBtn" type="button" :class="isDanger ? 'danger' : 'primary'" @click="close(true)">{{ action }}</button>
    </div>
  </dialog>
</template>
