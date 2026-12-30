import { computed, ref, shallowRef, watch } from 'vue'
import { api, ApiError } from './client'
import { context } from '../stores/workspace'

export interface StorageOption { id:string; name:string; isDefault:boolean }
export interface Location {
  name:string; bucket:string; region:string; addressStyle:'PATH'|'VIRTUAL_HOST'; endpoint:string; publicUrl:string
}
export interface Storage extends Location, StorageOption {
  enabled:boolean; fileCount:number; locationLocked:boolean; version:string
}
export interface Asset {
  id:string; version:string; originalName:string; storageId:string; storageName:string; objectKey:string; url:string
  extension:string; fileSize:number; contentType:string; fileType:'IMAGE'|'DOCUMENT'|'ARCHIVE'
  state:'PERMANENT'|'TEMPORARY'|'REFERENCED'; uploaderName:string; uploaderId:string; createdAt:string
  expireAt?:string; referenceCount:number
}
export interface Reference { moduleCode:string; businessType:string; businessId:string; fieldCode:string }
export type Detail<T> = T & {etag:string}
export interface Page<T> { items:T[]; total:number; nextCursor?:string }
export const defaultStorage=shallowRef<StorageOption>()
watch(()=>context.value?.memberId,()=>{ defaultStorage.value=undefined })

export function oss<T>(path:string,method='GET',data?:unknown,etag?:string) {
  return api<T>(path,method,data,etag,'oss')
}
export async function options() {
  const result=await oss<{storages:StorageOption[]}>('/files/options')
  defaultStorage.value=result.storages.find(s=>s.isDefault)
  return result.storages
}
export function message(e:unknown) {
  if(e instanceof ApiError) return e.message
  return '请求未完成，请先刷新核对结果，切勿重复提交。'
}
export function conflict(e:unknown) {
  return e instanceof ApiError && [409,412,428].includes(e.status)
}
export const size=(n:number)=>n>=1048576?(n/1048576).toFixed(2)+' MB':n>=1024?(n/1024).toFixed(1)+' KB':n+' B'
export const time=(iso:string)=>new Date(iso).toLocaleString('sv-SE',{hour12:false}).slice(0,16)

export function useList<T extends Page<unknown>>(path:string) {
  const result=shallowRef<T>(), busy=ref(false), error=ref(''), notice=ref('')
  const page=ref(1)
  const cursors=['']
  let serial=0, filters:Record<string,string>={}
  async function load(next:Record<string,string>|number=1) {
    const ticket=++serial
    const index=typeof next==='number'?next:1
    const args=typeof next==='number'?filters:next
    const query=new URLSearchParams()
    for(const [key,value] of Object.entries(args)) if(value) query.set(key,value)
    if(index>1) query.set('cursor',cursors[index-1])
    busy.value=true
    error.value=''
    try {
      const data=await oss<T>(path+'?'+query)
      if(ticket!==serial)return
      result.value=data
      page.value=index
      filters=args
      cursors.length=index
      if(data.nextCursor)cursors.push(data.nextCursor)
    } catch(e) { if(ticket===serial)error.value=message(e) }
    finally { if(ticket===serial)busy.value=false }
  }
  return {result,busy,error,notice,page,load,hasNext:computed(()=>!!result.value?.nextCursor)}
}
