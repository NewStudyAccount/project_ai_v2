import { computed, onMounted, onUnmounted, ref, shallowReactive, watch } from 'vue'
import { api, ApiError } from './client'
import { context } from '../stores/workspace'

export const root = '/dictionaries'
export const colors = {blue:'蓝色', green:'绿色', amber:'橙色', red:'红色', violet:'紫色', gray:'灰色'}
export type Color = keyof typeof colors
export interface Option {
  value:string; label:string; color:Color; parent:string|null
  sort:number; enabled:boolean; remark:string|null
}
export interface View {
  field:string; code:string; version:string; defaultValue:string|null
  structure:'TREE'|'FLAT'; items:Option[]
}
export interface Head {
  id:string; code:string; name:string; version:string; description:string|null
  origin:'SYSTEM'|'BUSINESS'; structure:View['structure']; enabled:boolean; defaultItemId:string|null
}
export interface Entry {id:string; option:Option}
export interface Detail {head:Head; items:Entry[]}
export interface References {
  bindings:number; positions:string[]; available:boolean
  total:number|null; counts:{value:string; count:number}[]
}
export interface History {
  id:string; actionCode:string; actorId:string|null; outcome:string; createdAt:string
  reason:string; requestId:string; detail:Record<string,unknown>
}
export const fields = {
  member:'sys.member.enabled',role:'sys.role.roleType',permission:'sys.permission.sensitivity',
  menu:'sys.menu.nodeType',audit:'sys.audit.outcome',
} as const
export const attributes = {member:'enabled',role:'roleType',permission:'sensitivity',menu:'nodeType',audit:'outcome'}
const views = shallowReactive(new Map<string,View>())
const generation = ref(0)
const pending = new Map<string,Promise<void>>()
const requests = new Map<string,number>()
let serial=0
const channel = typeof BroadcastChannel==='function'?new BroadcastChannel('scaffold-app.dictionary'):null
export function invalidate(notify=false) {
  pending.clear()
  requests.clear()
  views.clear()
  generation.value++
  if(notify) channel?.postMessage('invalidate')
}
if(channel) channel.onmessage = e => { if(e.data==='invalidate') invalidate() }
watch(()=>JSON.stringify([context.value?.memberId,context.value?.permissions,context.value?.roles,context.value?.policyVersion]),
  ()=>invalidate(),{flush:'sync'})
export const revision = computed(()=>generation.value)

export function loadFields(keys:string[]):Promise<void> {
  const current=generation.value
  const fields=[...new Set(keys)].sort()
  const key=fields.join(',')
  const existing=pending.get(key)
  if(existing) return existing
  const ticket=++serial
  fields.forEach(f=>requests.set(f,ticket))
  const task=api<View[]>(root+'/options','POST',{fields}).then(list=>{
    if(current!==generation.value) return
    if(!Array.isArray(list)||list.length!==fields.length||list.some((v,i)=>v.field!==fields[i] ||
      typeof v.version!=='string'||!/^[1-9]\d*$/.test(v.version)||!Array.isArray(v.items) ||
      v.items.some(o=>typeof o.value!=='string'||typeof o.label!=='string')))
      throw new ApiError(503,'字典响应格式错误')
    for(const v of list) {
      if(requests.get(v.field)!==ticket) continue
      const prior=views.get(v.field)
      if(!prior||prior.code!==v.code||BigInt(v.version)>BigInt(prior.version)) views.set(v.field,v)
    }
  }).catch(e=>{
    if(current===generation.value) {
      fields.forEach(f=>{if(requests.get(f)===ticket)views.delete(f)})
      throw e
    }
  }).finally(()=>{if(pending.get(key)===task) pending.delete(key)})
  pending.set(key,task)
  return task
}

export function useDictionary(field:string) {
  const error=ref(''),loading=ref(false)
  let seq=0
  async function refresh(){
    const id=++seq
    error.value=''
    if(!context.value){loading.value=false;return}
    loading.value=true
    try {await loadFields([field])}
    catch(e){if(id===seq) error.value=e instanceof Error?e.message:'字典加载失败'}
    finally {if(id===seq) loading.value=false}
  }
  watch(revision,refresh)
  onMounted(()=>{void refresh();window.addEventListener('focus',refresh)})
  onUnmounted(()=>{seq++;window.removeEventListener('focus',refresh)})
  return {view:computed(()=>views.get(field)),error,loading,refresh}
}
export function lookup(field:string,value:unknown) {
  return views.get(field)?.items.find(o=>o.value===String(value))
}
export function ordered(items:Option[],parent:string|null=null):Option[] {
  const groups=new Map<string|null,Option[]>()
  for(const o of items){
    const group=groups.get(o.parent)??[]
    group.push(o)
    groups.set(o.parent,group)
  }
  function list(key:string|null):Option[]{
    return (groups.get(key)??[]).sort((a,b)=>a.sort-b.sort||(a.value<b.value?-1:a.value>b.value?1:0))
      .flatMap(o=>[o,...list(o.value)])
  }
  return list(parent)
}
export function lineage(items:Option[],node:Option) {
  const path=[node]
  while(path[0].parent && path.length<4) {
    const parent=items.find(o=>o.value===path[0].parent)
    if(!parent) break
    path.unshift(parent)
  }
  return path
}
export function selectable(items:Option[],o:Option) {
  return !items.some(i=>i.parent===o.value)&&lineage(items,o).every(i=>i.enabled)
}
export function asView(d:Detail):View {
  const {code,version,structure,defaultItemId,enabled}=d.head
  const options=d.items.map(i=>i.option)
  const items=options.map(o=>({...o,enabled:enabled&&lineage(options,o).every(i=>i.enabled)}))
  return {field:code,code,version,structure,items,
    defaultValue:enabled?d.items.find(i=>i.id===defaultItemId)?.option.value??null:null}
}
