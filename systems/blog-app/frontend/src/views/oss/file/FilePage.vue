<script setup lang="ts">
import { computed, ref, shallowRef, watch } from 'vue'
import { useRoute } from 'vue-router'
import { ElDropdown, ElDropdownMenu, ElDropdownItem, ElSkeleton } from 'element-plus'
import { hasPermission, allowed } from '../../../stores/workspace'
import { useList } from '../../../api/oss/common'
import { conflict, message } from '../../../utils/oss/error'
import { defaultStorage, refreshStorageOptions } from '../../../stores/oss/storage'
import type { Detail, StorageOption } from '../../../types/oss/common'
import { deleteFile, getFile, listFiles, listFileReferences } from '../../../api/oss/file'
import { size } from '../../../utils/file'
import { time } from '../../../utils/date'
import type { Asset, FileState, FileType, Reference } from '../../../types/oss/file'
import Pager from '../components/Pager.vue'
import Overlay from '../components/Overlay.vue'
import UploadDialog from './UploadDialog.vue'

const route=useRoute()
const labels={PERMANENT:'长期保存',REFERENCED:'已引用',TEMPORARY:'临时文件'}
const tabs=[['','全部文件','all'],['PERMANENT','长期保存','permanent'],['REFERENCED','已引用','referenced'],['TEMPORARY','临时文件','temporary']] as const
const {result,busy,error,notice,page,load,hasNext}=useList(listFiles)
const q=ref(''),storageId=ref(''),fileType=ref<FileType | ''>(''),state=ref<FileState | ''>('')
const choices=ref<StorageOption[]>([]),target=shallowRef<StorageOption>()
const detail=shallowRef<Detail<Asset>>(),preview=shallowRef<Asset>(),deleting=shallowRef<Detail<Asset>>()
const reason=ref(''),working=ref(false),stale=ref(false),alert=ref(''),detailAlert=ref(''),copied=ref('')
const referenceRows=ref<Reference[]>([]),nextRef=ref<string>(),refBusy=ref(false)
const manual=ref(''),ready=ref(false)
const hasFilter=computed(()=>!!(q.value||storageId.value||fileType.value||state.value))
const canPreview=(f:Asset)=>f.fileType==='IMAGE'||f.extension==='pdf'
const canDelete=computed(()=>hasPermission('oss.file.delete'))
const canReference=computed(()=>hasPermission('oss.file.reference'))
function search(tab: FileState | '' = ''){
  state.value=tab
  return load({q:q.value.trim(),storageId:storageId.value,fileType:fileType.value || undefined,state:tab || undefined})
}
function reset(id=''){
  q.value='';storageId.value=id;fileType.value=''
  void search()
}
async function refreshOptions(){
  try {choices.value=await refreshStorageOptions();ready.value=true}
  catch(e){error.value=message(e);ready.value=false}
}
function reload(){ void search(state.value); void refreshOptions() }
watch(()=>route.query.storageId,id=>{
  reset(typeof id==='string'?id:'')
  void refreshOptions()
},{immediate:true})
async function openUpload(){
  await refreshOptions()
  if(ready.value)target.value=defaultStorage.value
}
async function copy(f:Asset){
  try{
    await navigator.clipboard.writeText(f.url)
    if(detail.value)copied.value='已复制公共链接'
    else notice.value='已复制「'+f.originalName+'」的公共链接'
  }catch{manual.value=f.url}
}
async function references(f:Asset,cursor?:string){
  refBusy.value=true;detailAlert.value=''
  try{
    const data=await listFileReferences(f.id, cursor)
    if(detail.value?.id===f.id){
      referenceRows.value.push(...data.items)
      nextRef.value=data.nextCursor
    }
  }catch(e){detailAlert.value=message(e)}
  finally{refBusy.value=false}
}
async function open(f:Asset,remove=false){
  if(working.value)return
  working.value=true;notice.value='';error.value='';alert.value='';detailAlert.value='';copied.value=''
  try{
    const row=await getFile(f.id)
    if(remove && !row.referenceCount){
      deleting.value=row
      reason.value='';stale.value=false
    }else{
      detail.value=row
      referenceRows.value=[];nextRef.value=undefined
      if(canReference.value&&row.referenceCount)void references(row)
    }
  }catch(e){if(detail.value)detailAlert.value=message(e);else error.value=message(e)}
  finally{working.value=false}
}
async function remove(){
  const item=deleting.value
  if(!item||working.value||stale.value)return
  if(!reason.value.trim()){alert.value='请填写删除原因';return}
  working.value=true;alert.value=''
  try {
    await deleteFile(item.id, item.etag, reason.value.trim())
    deleting.value=undefined;detail.value=undefined
    notice.value='文件已删除'
    reload()
  }catch(e){
    stale.value=conflict(e)
    alert.value=message(e)+(stale.value?' 请关闭并重新核对文件详情。':'')
  }finally{working.value=false}
}
</script>

<template>
  <section class="oss screen">
    <div class="crumb">对象存储　›　文件管理</div>
    <div class="heading"><h1>文件管理</h1>
      <button v-if="hasPermission('oss.file.upload')" class="primary" :disabled="!ready||!defaultStorage" @click="openUpload">
        <svg viewBox="0 0 24 24"><path d="M12 16V3m-5 5 5-5 5 5M3 15v4a2 2 0 0 0 2 2h14a2 2 0 0 0 2-2v-4"/></svg> 上传文件
      </button>
    </div>
    <p v-if="ready&&!defaultStorage" class="warn">尚未配置默认存储。
      <RouterLink v-if="allowed('ossStorage')" to="/oss/storages">前往存储配置</RouterLink><span v-else>请联系管理员。</span>
    </p>
    <form class="filters panel" @submit.prevent="search()">
      <label>文件名称<input v-model="q" type="search" maxlength="255" placeholder="搜索文件名称"></label>
      <label>所属存储<select v-model="storageId"><option value="">全部存储</option>
        <option v-for="s in choices" :key="s.id" :value="s.id">{{s.name}}</option>
        <option v-if="storageId&&!choices.some(s=>s.id===storageId)" :value="storageId">指定存储</option>
      </select></label>
      <label>文件类型<select v-model="fileType"><option value="">全部类型</option><option value="IMAGE">图片</option>
        <option value="DOCUMENT">文档</option><option value="ARCHIVE">压缩包</option>
      </select></label>
      <div class="actions"><button :disabled="busy">查询</button><button type="button" @click="reset()">重置</button></div>
    </form>
    <div v-if="error" role="alert">{{error}} <button @click="reload">刷新</button></div>
    <div v-if="notice" role="status">{{notice}}</div>
    <div class="panel list" :aria-busy="busy">
      <div class="bar">
        <div class="segments">
          <button v-for="[key,label,count] in tabs" :key="key" :aria-pressed="state===key" @click="search(key)">
            {{label}} <span>{{result?.counts[count]??0}}</span>
          </button>
        </div>
        <small v-if="busy">更新中…</small>
        <button class="text" @click="search('TEMPORARY')">
          <svg viewBox="0 0 24 24"><path d="M3 12a9 9 0 1 0 18 0 9 9 0 1 0-18 0M12 7v5l4 2"/></svg> 临时文件清理
        </button>
      </div>
      <p class="info" v-if="state==='TEMPORARY'">临时文件 24 小时内未绑定业务将进入清理范围。系统每 10 分钟扫描一次，实际删除时间可能延后。</p>
      <ElSkeleton v-if="!result&&busy" :rows="7" :throttle="200"/>
      <template v-if="result">
        <div v-if="!result.items.length" class="empty">
          {{hasFilter?'没有符合条件的文件':'暂无文件'}}
          <button class="text" v-if="hasFilter" @click="reset()">清空筛选</button>
        </div>
        <div v-else class="table-wrap">
          <table aria-label="文件列表"><thead><tr><th>文件名称</th><th class="num secondary">大小</th><th>所属存储</th><th>文件状态</th>
            <th class="secondary">上传人</th><th>{{state==='TEMPORARY'?'到期时间':'上传时间'}}</th><th>操作</th></tr></thead>
            <tbody><tr v-for="f in result.items" :key="f.id">
              <td><div class="object">
                <img v-if="f.fileType==='IMAGE'" class="thumb" :src="f.url" alt="" loading="lazy" referrerpolicy="no-referrer">
                <span v-else class="doc" :class="f.extension">{{f.extension.slice(0,3).toUpperCase()}}</span>
                <button class="name" :title="f.originalName" @click="open(f)">{{f.originalName}}</button>
              </div></td>
              <td class="num secondary" data-label="大小">{{size(f.fileSize)}}</td>
              <td data-label="所属存储">{{f.storageName}}</td>
              <td><span class="badge" :class="f.state">{{labels[f.state]}}</span></td>
              <td class="secondary" data-label="上传人">{{f.uploaderName}}</td>
              <td :data-label="state==='TEMPORARY'?'到期时间':'上传时间'">{{time(state==='TEMPORARY'&&f.expireAt?f.expireAt:f.createdAt)}}</td>
              <td><div class="actions ops">
                <button class="text" @click="open(f)">详情</button>
                <button class="text" :aria-label="'复制 '+f.originalName+' 公共链接'" title="复制公共链接" @click="copy(f)">
                  <svg viewBox="0 0 24 24"><path d="M10 13a5 5 0 0 0 7 0l3-3a5 5 0 0 0-7-7l-2 2M14 11a5 5 0 0 0-7 0l-3 3a5 5 0 1 0 7 7l2-2"/></svg>
                </button>
                <ElDropdown trigger="click">
                  <button class="text" :aria-label="f.originalName+' 更多操作'">•••</button>
                  <template #dropdown><ElDropdownMenu>
                    <ElDropdownItem v-if="canPreview(f)" @click="preview=f">预览</ElDropdownItem>
                    <ElDropdownItem><a :href="f.url" :download="f.originalName" target="_blank" rel="noopener noreferrer">下载</a></ElDropdownItem>
                    <ElDropdownItem v-if="canDelete" divided @click="open(f,true)">删除文件</ElDropdownItem>
                  </ElDropdownMenu></template>
                </ElDropdown>
              </div></td>
            </tr></tbody>
          </table>
        </div>
        <Pager :total="result.total" :page="page" :next="hasNext" :busy="busy" @change="load"/>
      </template>
    </div>

    <UploadDialog v-if="target" :target="target" @close="target=undefined" @changed="reset();refreshOptions()"/>
    <Overlay v-if="detail" title="文件详情" mode="drawer" @close="detail=undefined">
      <div class="inside">
        <h2>{{detail.originalName}}</h2>
        <dl>
          <dt>文件状态</dt><dd>{{labels[detail.state]}}</dd>
          <dt>所属存储</dt><dd>{{detail.storageName}}</dd>
          <dt>类型</dt><dd>{{detail.contentType}}</dd>
          <dt>大小</dt><dd>{{size(detail.fileSize)}}（{{detail.fileSize}} 字节）</dd>
          <dt>上传人</dt><dd>{{detail.uploaderName}}</dd><dt>上传时间</dt><dd>{{time(detail.createdAt)}}</dd>
          <template v-if="detail.expireAt"><dt>到期时间</dt><dd>{{time(detail.expireAt)}}</dd></template>
          <dt>对象路径</dt><dd><code>{{detail.objectKey}}</code></dd>
        </dl>
        <div class="bar"><strong>公共链接</strong><button class="text" @click="copy(detail)">复制链接</button></div>
        <code>{{detail.url}}</code><small>任何获得链接的人都可以读取文件。</small>
        <div role="status" v-if="copied">{{copied}}</div>
        <strong>业务引用 · {{detail.referenceCount}}</strong>
        <p v-if="detail.referenceCount" class="warn">请在对应业务中解除全部引用后再删除。</p>
        <p v-else>{{detail.expireAt?'未绑定的临时文件到期后将被清理。':'独立上传的文件长期保存。'}}</p>
        <div v-for="r in referenceRows" :key="[r.moduleCode,r.businessType,r.businessId,r.fieldCode].join('.')">
          {{r.moduleCode}} / {{r.businessType}} / {{r.fieldCode}}<br><small>{{r.businessId}}</small>
        </div>
        <button v-if="nextRef" :disabled="refBusy" @click="references(detail,nextRef)">更多引用</button>
        <div v-if="detailAlert" role="alert">{{detailAlert}}</div>
        <footer>
          <button v-if="canDelete" class="text remove" :disabled="!!detail.referenceCount||working" @click="open(detail,true)">删除</button>
          <div class="actions">
            <a :href="detail.url" :download="detail.originalName" target="_blank" rel="noopener noreferrer">下载</a>
            <button v-if="canPreview(detail)" class="primary" @click="preview=detail">预览</button>
          </div>
        </footer>
      </div>
    </Overlay>
    <Overlay v-if="preview" title="文件预览" mode="wide" @close="preview=undefined">
      <div class="inside">
        <strong>{{preview.originalName}}</strong>
        <img v-if="preview.fileType==='IMAGE'" class="picture" :src="preview.url" :alt="preview.originalName" referrerpolicy="no-referrer">
        <iframe v-else :src="preview.url" :title="preview.originalName" referrerpolicy="no-referrer"/>
        <footer><span>{{size(preview.fileSize)}} · {{preview.storageName}}</span>
          <a :href="preview.url" :download="preview.originalName" target="_blank" rel="noopener noreferrer">下载</a>
        </footer>
      </div>
    </Overlay>
    <Overlay v-if="deleting" title="删除文件" :busy="working" @close="deleting=undefined">
      <form @submit.prevent="remove">
        <p>确认从「{{deleting.storageName}}」删除 {{deleting.originalName}}？原公共链接将失效。</p>
        <label>删除原因<textarea v-model="reason" required maxlength="200" rows="2" placeholder="请填写删除原因"/></label>
        <div v-if="alert" role="alert">{{alert}}</div>
        <footer><button type="button" autofocus :disabled="working" @click="deleting=undefined">取消</button>
          <button class="danger" :disabled="working||stale">{{working?'删除中…':'确认删除'}}</button>
        </footer>
      </form>
    </Overlay>
    <Overlay v-if="manual" title="复制公共链接" @close="manual=''">
      <div class="inside"><label>请手动复制以下链接<textarea :value="manual" readonly rows="4" autofocus @focus="($event.target as HTMLTextAreaElement).select()"/></label></div>
    </Overlay>
  </section>
</template>
