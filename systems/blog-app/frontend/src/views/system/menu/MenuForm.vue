<script setup lang="ts">
import { computed, reactive, ref } from 'vue'
import { flatten } from '../../../utils/system/menu'
import type { Node, Registered } from '../../../types/system/menu'
import { fields,lookup } from '../../../stores/system/dictionary'
const props=defineProps<{nodes:Node[];pages:Registered[];existing?:Node}>()
const original=props.existing
const kind=ref(original?.nodeType || 'DIRECTORY')
const blank=()=>({name:'',parentId:'',routeKey:'',icon:'',sortNo:10,visible:true,pageId:'',permissionCode:''})
const drafts=reactive({DIRECTORY:blank(),PAGE:blank(),BUTTON:blank()})
const form=computed(()=>drafts[kind.value])
if (original) Object.assign(form.value,{name:original.name,parentId:original.parentId||'',icon:original.icon||'',sortNo:original.sortNo,visible:original.visible})
const nodes=computed(()=>flatten(props.nodes))
const parents=computed(()=>nodes.value.filter(n=>n.nodeType==='DIRECTORY'&&(!original||!flatten([original]).some(x=>x.id===n.id))))
const mounted=computed(()=>nodes.value.filter(n=>n.nodeType==='PAGE'))
const missing=computed(()=>!original&&((kind.value==='PAGE'&&!props.pages.length)||(kind.value==='BUTTON'&&!mounted.value.length)))
function fill() {
  const page=props.pages.find(p=>p.key===form.value.routeKey)
  if (page) {form.value.name=page.name;form.value.icon=page.icon}
}
function data() {
  const {name,sortNo,parentId,visible,icon,routeKey,pageId,permissionCode}=form.value
  const base = { name: name.trim(), sortNo }
  if (kind.value === 'BUTTON') return { ...base, nodeType: 'BUTTON' as const, pageId, permissionCode }
  const location = { ...base, parentId: parentId || null, visible, icon }
  if (original) return location
  if (kind.value === 'PAGE') return { ...base, nodeType: 'PAGE' as const, parentId: location.parentId, visible, icon, routeKey }
  return { ...base, nodeType: 'DIRECTORY' as const, parentId: location.parentId, visible, icon }
}
defineExpose({data,missing})
</script>

<template>
  <label v-if="!existing">菜单类型<select v-model="kind"><option v-for="k in ['DIRECTORY','PAGE','BUTTON']" :key="k" :value="k">{{ lookup(fields.menu,k)?.label ?? k }}</option></select></label>
  <p v-if="missing" role="alert">{{kind==='PAGE'?'全部注册页面均已绑定':'请先挂载所属页面'}}</p>
  <label v-if="kind==='PAGE'&&!existing">注册页面<select v-model="form.routeKey" required @change="fill">
    <option value="">选择页面</option><option v-for="p in pages" :key="p.key" :value="p.key">{{ p.name }}</option>
  </select></label>
  <label v-if="kind==='BUTTON'">所属页面<select v-model="form.pageId" required>
    <option value="">选择页面</option><option v-for="p in mounted" :key="p.id" :value="p.id">{{p.name}}</option>
  </select></label>
  <label>{{kind==='BUTTON'?'按钮名称':'菜单名称'}}<input v-model.trim="form.name" required maxlength="80"></label>
  <label v-if="kind==='BUTTON'">权限码<input v-model="form.permissionCode" required maxlength="100" pattern="[a-z][a-z0-9_]{0,63}(\.[a-z][a-z0-9_]{0,63}){2}">
    <small>模块.资源.动作，各段以小写字母开头，仅含小写字母、数字和下划线。新码不会自动授权。</small>
  </label>
  <template v-else>
    <label>上级目录<select v-model="form.parentId"><option value="">顶层</option><option v-for="p in parents" :key="p.id" :value="p.id">{{p.name}}</option></select></label>
    <label>图标<input v-model.trim="form.icon" maxlength="64"></label>
    <label class="inline"><input type="checkbox" v-model="form.visible">在导航显示</label>
  </template>
  <label>排序<input type="number" min="-2147483648" max="2147483647" v-model.number="form.sortNo" required></label>
</template>
