<script setup lang="ts">
import { computed,ref } from 'vue'
import { flatten } from '../../../utils/system/menu'
import type { Node } from '../../../types/system/menu'
import type { Rule } from '../../../types/system/role'
import { scoped } from '../../../utils/system/permission'
import { words } from '../../../utils/system/display'
const props=defineProps<{nodes:Node[]; readonly:boolean}>()
const selected=defineModel<Rule[]>({required:true})
const folded=ref<string[]>([])
const entries=computed(()=>flatten(props.nodes))
const selectable=(nodes:Node[])=>flatten(nodes).filter(n=>n.permissionCode&&n.selectable)
const chosen=(n:Node)=>selected.value.some(r=>r.permissionCode===n.permissionCode)
const baseLocked=computed(()=>entries.value.filter(n=>n.permissionCode&&!n.selectable&&chosen(n)).length)
const count=(nodes:Node[])=>selectable(nodes).filter(chosen).length
const group=(n:Node)=>n.nodeType==='DIRECTORY'
const total=(n:Node)=>selectable(n.children).length
const checked=(n:Node)=>group(n)?total(n)>0 && count(n.children)===total(n):chosen(n)
function toggle(n:Node,on:boolean) {
  if (props.readonly) return
  if (group(n)) {selectable(n.children).forEach(child=>toggle(child,on)); return}
  if (!n.selectable||!n.permissionCode) return
  if (on) {
    if (n.pageId) {
      const page=entries.value.find(p=>p.id===n.pageId)
      if (!page || !page.selectable&&!chosen(page)) return
      toggle(page,true)
    }
    if (!chosen(n)) selected.value.push({...scoped(n.permissionCode),scopeType:n.scopes?.[0]||'ALL'})
  } else {
    const codes=flatten([n]).map(item=>item.permissionCode)
    selected.value=selected.value.filter(r=>!codes.includes(r.permissionCode))
  }
}
function show(nodes:Node[],level=0):{item:Node;level:number}[] {
  return nodes.flatMap(item=>[{item,level},...(folded.value.includes(item.id)?[]:show(item.children,level+1))])
}
function fold(id:string) {
  folded.value=folded.value.includes(id)?folded.value.filter(k=>k!==id):[...folded.value,id]
}
</script>

<template>
  <div class="actions">
    <span>{{ readonly?'已授权 '+selected.length:'已选 '+count(nodes)+' / 可分配 '+selectable(nodes).length+(baseLocked?'（另含 '+baseLocked+' 项基础锁定）':'') }}</span>
    <button type="button" @click="folded=[]">全部展开</button>
    <button type="button" @click="folded=entries.map(n=>n.id)">收起</button>
  </div>
  <div v-for="{item:n,level} in show(nodes)" :key="n.id" class="grant" :style="{paddingLeft:level*16+'px'}">
    <div class="actions">
      <button v-if="n.children.length" type="button" class="text" :aria-expanded="!folded.includes(n.id)" :aria-label="'展开或收起'+n.name" @click="fold(n.id)">{{folded.includes(n.id)?'＋':'−'}}</button>
      <label class="inline">
        <input type="checkbox" :checked="checked(n)" :indeterminate="group(n)&&count(n.children)>0&&count(n.children)<total(n)"
          :disabled="readonly||(group(n)?!total(n):!n.selectable)" @change="toggle(n,($event.target as HTMLInputElement).checked)">
        {{ n.name }}
      </label>
      <small>{{ n.permissionCode }} {{ n.lockedReason }} {{ !n.visible&&n.nodeType!=='BUTTON'?'未显示':'' }}</small>
    </div>
    <template v-if="n.scopes?.length && chosen(n)">
      <div v-for="rule in selected.filter(r=>r.permissionCode===n.permissionCode)" :key="selected.indexOf(rule)" class="actions">
        <select v-model="rule.scopeType" :disabled="readonly||!n.selectable" :aria-label="n.name+'范围'" @change="rule.scopeTarget=''">
          <option v-for="scope in n.scopes" :key="scope" :value="scope">{{words[scope]||scope}}</option>
        </select>
        <input v-if="!['ALL','SELF'].includes(rule.scopeType)" v-model="rule.scopeTarget" :disabled="readonly||!n.selectable" aria-label="范围目标" required>
        <button v-if="!readonly&&n.selectable" type="button" @click="selected.filter(r=>r.permissionCode===n.permissionCode).length===1 ? toggle(n,false) : selected.splice(selected.indexOf(rule),1)">移除范围</button>
      </div>
      <button v-if="!readonly&&n.selectable" type="button" @click="selected.push({...scoped(n.permissionCode!),scopeType:n.scopes[0]})">增加范围</button>
    </template>
  </div>
</template>
