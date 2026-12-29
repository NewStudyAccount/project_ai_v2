<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from 'vue'

const props=defineProps<{title:string; busy?:boolean; mode?:'wide'|'confirm'|'drawer'}>()
const emit=defineEmits<{close:[]}>()
const dialog=ref<HTMLDialogElement>()
const previous=document.activeElement
function close(){ if(!props.busy) emit('close') }
onMounted(()=>dialog.value?.showModal())
onBeforeUnmount(()=>{
  dialog.value?.close()
  if(previous instanceof HTMLElement && previous.isConnected)previous.focus({preventScroll:true})
})
</script>

<template>
  <dialog ref="dialog" :aria-label="title" :class="{confirm:mode!=='drawer',wide:mode==='wide'}" @cancel.prevent="close">
    <div class="oss-title actions">
      <h2>{{ title }}</h2>
      <button type="button" class="text" aria-label="关闭" :disabled="busy" @click="close">✕</button>
    </div>
    <slot/>
  </dialog>
</template>
