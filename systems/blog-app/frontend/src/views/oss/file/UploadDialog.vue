<script setup lang="ts">
import { computed, onBeforeUnmount, ref } from 'vue'
import { conflict, message } from '../../../utils/oss/error'
import type { StorageOption } from '../../../types/oss/common'
import { size } from '../../../utils/file'
import { uploadFile } from '../../../api/oss/file'
import Overlay from '../components/Overlay.vue'

const props=defineProps<{target:StorageOption}>()
const emit=defineEmits<{close:[];changed:[]}>()
interface Entry {file:File; state:'等待上传'|'上传中'|'上传成功'|'未完成'; error?:string}
const queue=ref<Entry[]>([])
const reason=ref(''),busy=ref(false),error=ref(''),drag=ref(false),stale=ref(false)
const picker=ref<HTMLInputElement>()
const pending=computed(()=>queue.value.filter(i=>i.state==='等待上传'))
const accept='.jpg,.jpeg,.png,.webp,.pdf,.doc,.docx,.ppt,.pptx,.xls,.xlsx,.txt,.zip,.rar,.7z'
let disposed=false
onBeforeUnmount(()=>{disposed=true})
function add(files:FileList|null|undefined){
  drag.value=false
  if(!files||busy.value||stale.value)return
  const invalid:string[]=[]
  for(const file of Array.from(files)){
    if(queue.value.length>=10){invalid.push('每次最多选择 10 个文件');break}
    if(!file.size || file.size>52428800)invalid.push(file.name+' 为空或超过 50 MiB')
    else if(!accept.split(',').includes(file.name.slice(file.name.lastIndexOf('.')).toLowerCase()))invalid.push(file.name+' 格式不支持')
    else queue.value.push({file,state:'等待上传'})
  }
  error.value=invalid.join('，')
  if(picker.value)picker.value.value=''
}
async function upload(){
  if(busy.value||!pending.value.length||stale.value)return
  if(!reason.value.trim()){error.value='请填写上传原因';return}
  error.value=''
  busy.value=true
  let changed=false
  try{
    for(const item of pending.value){
      if(disposed)break
      item.state='上传中'
      try {
        await uploadFile({ file: item.file, storageId: props.target.id, reason: reason.value.trim() })
        item.state='上传成功'
        changed=true
      }catch(e){
        item.state='未完成'
        item.error=message(e)
        if(conflict(e)){
          stale.value=true
          error.value='默认存储或文件状态已变更。请关闭并核对上传结果，再重新选择待上传文件。'
          break
        }
      }
    }
  }finally{
    busy.value=false
    if(!disposed&&(changed||stale.value))emit('changed')
  }
}
</script>

<template>
  <Overlay title="上传文件" mode="wide" :busy="busy" @close="emit('close')">
    <form @submit.prevent="upload">
      <div class="bar"><strong>写入默认存储</strong><span>{{target.name}}</span></div>
      <div class="drop" :class="{over:drag}" @dragover.prevent="drag=true" @dragleave="drag=false" @drop.prevent="add($event.dataTransfer?.files)">
        <svg viewBox="0 0 24 24"><path d="M12 16V3m-5 5 5-5 5 5M3 15v4a2 2 0 0 0 2 2h14a2 2 0 0 0 2-2v-4"/></svg>
        <strong>将文件拖到这里，或点击选择文件</strong>
        <small>图片、文档或压缩包，单个最大 50 MiB，每次最多 10 个</small>
        <input hidden type="file" ref="picker" :accept="accept" multiple @change="add(picker?.files)">
        <button type="button" :disabled="busy||stale||queue.length>=10" @click="picker?.click()">选择文件</button>
      </div>
      <div v-if="queue.length" class="queue" aria-live="polite">
        <div class="bar" v-for="(item,i) in queue" :key="i">
          <div>{{item.file.name}}<br><small>{{size(item.file.size)}} · {{item.state}}</small>
            <div v-if="item.error" role="alert">{{item.error}}</div>
          </div>
          <button type="button" class="text" v-if="item.state!=='上传成功'" :disabled="busy" :aria-label="'移除 '+item.file.name" @click="queue.splice(i,1)">移除</button>
        </div>
      </div>
      <p class="info">管理端上传的文件长期保存。任何获得链接的人均可读取，请勿上传敏感内容。</p>
      <label>上传原因<input v-model="reason" :disabled="busy" required maxlength="200" placeholder="请填写本次上传原因"></label>
      <div v-if="error" role="alert">{{error}}</div>
      <footer>
        <button type="button" :disabled="busy" @click="emit('close')">关闭</button>
        <button class="primary" :disabled="!pending.length||busy||stale">{{busy?'上传中…':'开始上传 ('+pending.length+')'}}</button>
      </footer>
    </form>
  </Overlay>
</template>
