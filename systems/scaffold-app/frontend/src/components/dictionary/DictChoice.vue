<script setup lang="ts">
import { computed,ref,watch,useId } from 'vue'
import { lineage, ordered, selectable } from '../../utils/system/dictionary'
import type { View, Option } from '../../types/system/dictionary'
const props=defineProps<{
  view?:View; mode?:'radio'|'multiple'|'cascade'|'select'; history?:boolean; initial?:boolean
  placeholder?:string; disabled?:boolean
}>()
const model=defineModel<string|string[]>()
const sorted=computed(()=>ordered(props.view?.items??[]))
const leaves=computed(()=>sorted.value.filter(o=>props.history?!sorted.value.some(x=>x.parent===o.value):selectable(sorted.value,o)))
const selected=computed(()=>Array.isArray(model.value)?model.value:[model.value].filter((x):x is string=>!!x))
const stale=computed(()=>selected.value.filter(v=>!leaves.value.some(o=>o.value===v)))
function display(o:Option){return lineage(sorted.value,o).map(x=>x.label).join(' / ')+(o.enabled?'':'（已停用）')}
function staleText(v:string){const o=sorted.value.find(x=>x.value===v);return o?display(o):v+'（未匹配）'}
const groupName=useId()
const path=ref<string[]>([])
watch(()=>props.view?.field,()=>{
  const value=props.view?.defaultValue
  if(props.initial && !selected.value.length && value && leaves.value.some(x=>x.value===value))
    model.value=props.mode==='multiple'?[value]:value
},{immediate:true})
watch([()=>props.view,model],()=>{
  const o=sorted.value.find(x=>x.value===model.value)
  if(o) path.value=lineage(sorted.value,o).map(i=>i.value)
  else if(model.value) path.value=[]
},{immediate:true})
const levels=computed(()=>{
  const rows:Option[][]=[]
  const eligible=new Set(leaves.value.flatMap(o=>lineage(sorted.value,o).map(x=>x.value)))
  let parent:string|null=null
  for(let level=0;level<3;level++) {
    const group=sorted.value.filter(o=>o.parent===parent && eligible.has(o.value))
    if(!group.length)break
    rows.push(group)
    const current=group.find(x=>x.value===path.value[level])
    if(!current)break
    parent=current.value
  }
  return rows
})
function choose(index:number,value:string){
  path.value=path.value.slice(0,index)
  if(value)path.value.push(value)
  model.value=leaves.value.some(x=>x.value===value)?value:''
}
function values(e:Event){
  const values=Array.from((e.target as HTMLSelectElement).selectedOptions,o=>o.value)
  model.value=[...new Set([...stale.value,...values])]
}
</script>
<template>
  <div v-if="mode==='cascade'" class="choices">
    <select v-for="(level,i) in levels" :key="i" :aria-label="'第'+(i+1)+'级分类'" :value="path[i]||''"
      :disabled="disabled" @change="choose(i,($event.target as HTMLSelectElement).value)">
      <option value="">请选择第 {{i+1}} 级</option>
      <option v-for="o in level" :key="o.value" :value="o.value">{{o.label}}</option>
    </select>
    <small v-if="!levels.length">暂无可选项</small>
    <small v-for="v in stale" :key="v">{{staleText(v)}}</small>
  </div>
  <div v-else-if="mode==='radio'" class="choices">
    <label v-for="o in leaves" :key="o.value" class="inline">
      <input type="radio" :name="groupName" v-model="model" :disabled="disabled" :value="o.value">{{display(o)}}
    </label>
    <small v-for="v in stale" :key="v">{{staleText(v)}}</small>
  </div>
  <select v-else-if="mode==='multiple'" multiple :disabled="disabled||!view" @change="values">
    <option v-for="v in stale" :key="v" :value="v" selected disabled>{{staleText(v)}}</option>
    <option v-for="o in leaves" :key="o.value" :value="o.value" :selected="selected.includes(o.value)">{{display(o)}}</option>
  </select>
  <select v-else :value="model||''" :disabled="disabled||!view" @change="model=($event.target as HTMLSelectElement).value">
    <option value="">{{placeholder||'请选择'}}</option>
    <option v-for="v in stale" :key="v" :value="v" disabled>{{staleText(v)}}</option>
    <option v-for="o in leaves" :key="o.value" :value="o.value">{{display(o)}}</option>
  </select>
</template>
<style scoped>
.choices{display:grid;gap:10px}select{width:100%}input[type=radio]{min-height:18px;accent-color:var(--ui-primary)}
</style>
