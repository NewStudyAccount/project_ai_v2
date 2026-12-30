<script setup lang="ts">
import { computed, onMounted, onUnmounted, reactive, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { api, refresh, type List } from '../../api/client'
import { canWrite, context, flatten, hasPermission, hasRole, type Node } from '../../stores/workspace'
import { type StandardKey as Key, type StandardPage as Page } from '../../router/pages'
import { labels, type Row, type Registered } from './model'
import { format } from '../../utils/format'
import { resources } from '../../api/system'
import Editor from './components/ManagementEditor.vue'
import DictChoice from '../../components/DictChoice.vue'
import DictTag from '../../components/DictTag.vue'
import { fields,attributes,useDictionary,lookup } from '../../api/dictionary'

const props=defineProps<{page:Page}>()
const key=props.page.key
const router=useRouter()
const dict=useDictionary(fields[key])
const cols:Record<Key,string[]>={
  member:['displayName','id',...(hasRole('ADMIN')?['systemRole']:[]),'roles','enabled','pendingEnabled'],role:['name','code','roleType','memberCount','enabled'],
  permission:['name','code','sensitivity','origin','adminOnly','lifecycle'],menu:['name','nodeType','permissionCode','sortNo','visible'],
  audit:['actionCode','targetId','actorId','outcome','createdAt'],
}
const filters:Record<Key,string[]>={
  member:['id','roleId','enabled'],role:[],permission:['name','code','routeKey','adminOnly'],menu:[],
  audit:['moduleCode','targetId','actorId','outcome','requestId','from','to'],
}
const options:Record<string,string[]>={
  adminOnly:['true','false'],
}
const query=reactive<Record<string,string>>({})
const rows=ref<Row[]>([]), nodes=ref<Node[]>([]), registered=ref<Registered[]>([])
const loading=ref(false), error=ref(''), feedback=ref(''), version=ref('')
const history=ref<string[]>(['']),next=ref(''),folded=ref<string[]>([])
const editor=ref<InstanceType<typeof Editor>>()
const createLabel=key==='member'?'添加成员':key==='role'?'新增角色':key==='menu'?'新增菜单':''
const createAllowed=computed(()=>!!createLabel && canWrite(key==='member'?'member.add':key+'.write'))
let sequence=0
function toRows(items:Node[],level=0):Row[] {
  return items.flatMap(n=>[{...n,level},...(folded.value.includes(n.id)?[]:toRows(n.children,level+1))])
}
const table=computed(()=>key==='menu'?toRows(nodes.value):rows.value)
function toggle(id:string) { folded.value=folded.value.includes(id)?folded.value.filter(x=>x!==id):[...folded.value,id] }
function show(col:string,row:Row) {
  if (col==='memberCount'&&row.roleType==='SYSTEM'&&!hasRole('ADMIN')) return '—'
  if (col==='systemRole'&&!row.systemRole) return '未获授权'
  if (col==='displayName'&&!row.displayName) return context.value?.directory?'不可用用户':'未开通目录'
  if (col==='visible'&&row.nodeType==='BUTTON') return format('adminOnly',row.adminOnly)
  return format(col,row[col])
}
async function load(reset=false) {
  if(reset) history.value=['']
  const mine=++sequence
  loading.value=true
  error.value=''
  try {
    const params=new URLSearchParams()
    for(const [field,value] of Object.entries(query)) if(value)
      params.set(field,['from','to'].includes(field)?new Date(value).toISOString():value.trim())
    const cursor=history.value.at(-1)
    if(cursor) params.set('cursor',cursor)
    const data=await api<List<Row>&{version:string;pages?:Registered[]}>(resources[key]+'?'+params)
    if(mine!==sequence) return
    if(key==='menu') {
      nodes.value=data.items as unknown as Node[]
      registered.value=data.pages??[]
      version.value=data.version
    } else rows.value=data.items
    next.value=data.nextCursor??''
  } catch(e) {
    if(mine===sequence) error.value=e instanceof Error?e.message:'加载失败'
  } finally {if(mine===sequence) loading.value=false}
}
async function saved() {
  feedback.value='变更已保存'
  await refresh(true)
  if(hasPermission('sys.'+key+'.read')) await load(true)
}
function clear() { Object.keys(query).forEach(k=>delete query[k]);void load(true) }
function editRole(id:string) { void router.push({path:'/system/roles',query:{role:id}}) }
onMounted(()=>{
  void load()
  const role=router.currentRoute.value.query.role
  if(key==='role'&&typeof role==='string'&&/^[1-9][0-9]{17}$/.test(role)) {
    void editor.value?.open({id:role},'rules')
    void router.replace({query:{}})
  }
})
watch(()=>context.value?.policyVersion,()=>void load())
onUnmounted(()=>{sequence++})
</script>

<template>
  <section class="screen">
    <div class="heading">
      <div><h1>{{page.title}}</h1><p>{{page.help}}</p></div>
      <button v-if="createAllowed" class="primary" :disabled="loading||!!error||key==='member'&&!context?.directory" @click="editor?.open(undefined,'create')">＋ {{createLabel}}</button>
    </div>
    <div class="panel">
      <p v-if="dict.error.value" role="alert">{{dict.error.value}} <button @click="dict.refresh">重试字典</button></p>
      <form v-if="filters[key].length" class="filters" @submit.prevent="load(true)">
        <label v-for="field in filters[key]" :key="field">{{ field==='id'?'成员 ID':labels[field] }}
          <DictChoice v-if="field===attributes[key]" :view="dict.view.value" :model-value="query[field]" history placeholder="全部"
            @update:model-value="query[field]=String($event||'')"/>
          <select v-else-if="options[field]" :value="query[field]||''" @change="query[field]=($event.target as HTMLSelectElement).value">
            <option value="">全部</option>
            <option v-for="v in options[field]" :value="v" :key="v">{{format(field,v==='true')}}</option>
          </select>
          <input v-else :type="['from','to'].includes(field)?'datetime-local':'text'" v-model="query[field]">
        </label>
        <button class="primary" :disabled="loading">查询</button>
        <button type="button" @click="clear">重置</button>
      </form>
      <p v-if="key==='member'&&!context?.directory">未开通目录，当前仅显示本地成员信息。成员首次登录后自动建档。</p>
      <div v-if="key==='menu'" class="actions">
        <button @click="folded=[]">全部展开</button>
        <button @click="folded=flatten(nodes).map(row=>row.id)">收起</button>
      </div>
      <p v-if="feedback" role="status">{{ feedback }}</p>
      <p v-if="error" role="alert">{{error}} <button @click="load()">重试</button></p>
      <p v-if="loading" class="empty" aria-live="polite">{{table.length?'更新中…':'加载中…'}}</p>
      <div v-else-if="!error&&!table.length" class="empty">
        {{Object.values(query).some(Boolean)?'没有符合条件的记录':'暂无记录'}}
        <button v-if="Object.values(query).some(Boolean)" @click="clear">清除筛选</button>
      </div>
      <div v-else-if="!error" class="table-wrap">
        <table>
          <thead><tr><th v-for="col in cols[key]" :key="col">{{labels[col]}}</th><th>操作</th></tr></thead>
          <tbody><tr v-for="row in table" :key="String(row.id||row.code)">
            <td v-for="col in cols[key]" :key="col" :data-label="labels[col]">
              <span v-if="col==='name'&&key==='menu'" :style="{paddingLeft:Math.min(80,Number(row.level)*16)+'px'}">
                <button v-if="(row.children as Node[]).length" class="text" :aria-expanded="!folded.includes(String(row.id))" :aria-label="'切换'+row.name" @click="toggle(String(row.id))">{{folded.includes(String(row.id))?'＋':'−'}}</button>
              </span>
              <DictTag v-if="col===attributes[key]" :option="lookup(fields[key],row[col])" :value="String(row[col])" :show-state="!!dict.view.value"/>
              <span v-else :class="{badge:['enabled','lifecycle','outcome'].includes(col),positive:row[col]===true||['SUCCESS','ACTIVE'].includes(String(row[col]))}">{{show(col,row)}}</span>
            </td>
            <td>
              <button class="text" @click="editor?.open(row,'detail')">详情</button>
              <button class="text" v-if="key==='member'&&row.pendingEnabled==null&&canWrite('member.grant')" @click="editor?.open(row,'binding')">附加角色</button>
              <button class="text" v-if="key==='role'" @click="editor?.open(row,'rules')">{{canWrite('role.grant')&&(row.roleType==='CUSTOM'||row.code==='DEFAULT')?'配置权限':'查看权限'}}</button>
              <template v-if="key==='menu'&&canWrite('menu.write')">
                <button class="text" v-if="row.nodeType!=='BUTTON'" @click="editor?.open(row,'edit')">编辑</button>
                <button class="text remove" @click="editor?.open(row,'delete')">删除</button>
              </template>
            </td>
          </tr></tbody>
        </table>
      </div>
      <footer v-if="key!=='menu'">
        <span>第 {{history.length}} 页</span>
        <div class="actions">
          <button :disabled="loading||history.length===1" @click="history.pop();load()">上一页</button>
          <button :disabled="loading||!next" @click="history.push(next);load()">下一页</button>
        </div>
      </footer>
      <Editor ref="editor" :kind="key" :nodes="nodes" :pages="registered" :version="version" @saved="saved" @reload="load()" @role="editRole" />
    </div>
  </section>
</template>
