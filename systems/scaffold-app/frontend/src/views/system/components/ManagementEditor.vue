<script setup lang="ts">
import { computed,nextTick,ref } from 'vue'
import { api, ApiError, type List } from '../../../api/client'
import { canWrite, context, flatten, hasPermission, hasRole, type Node } from '../../../stores/workspace'
import { type StandardKey as Key } from '../../../router/pages'
import { collect, resources } from '../../../api/system'
import { difference, labels, type Registered, type Role, type Row, type Rule } from '../model'
import { format } from '../../../utils/format'
import { fields,attributes,lookup } from '../../../api/dictionary'
import DictTag from '../../../components/DictTag.vue'
import GrantTree from './GrantTree.vue'
import MenuForm from './MenuForm.vue'

const props=defineProps<{kind:Key;nodes:Node[];pages:Registered[];version:string}>()
const emit=defineEmits<{saved:[];reload:[];role:[id:string]}>()
const kind=props.kind
const path=resources[kind]
type Mode='detail'|'create'|'edit'|'copy'|'delete'|'status'|'rules'|'binding'|'effective'
const titles:Record<Mode,string>={detail:'详情',create:'新增',edit:'编辑',copy:'复制角色',delete:'删除',status:'调整状态',rules:'角色权限',binding:'分配角色',effective:'有效权限'}
const mode=ref<Mode>('detail')
const dialog=ref<HTMLDialogElement>(),confirmation=ref<HTMLDialogElement>(),menu=ref<InstanceType<typeof MenuForm>>()
const current=ref<Row>({}),reason=ref(''),name=ref(''),code=ref(''),description=ref(''),person=ref('')
const roles=ref<Role[]>([]),chosen=ref<string[]>([]),rules=ref<Rule[]>([])
const previous=computed(()=>current.value.roles as Role[]||[])
const locked=computed(()=>mode.value==='rules'&&(!canWrite('role.grant')||current.value.roleType!=='CUSTOM'&&current.value.code!=='DEFAULT'))
const writing=computed(()=>!['detail','effective'].includes(mode.value)&&!locked.value)
const busy=ref(false),saving=ref(false),error=ref(''),summary=ref(''),conflicts=ref<ApiError['conflicts']>([])
const effective=ref<{computedAt:string;visibility:string;permissions:{permissionCode:string;scopes:Rule[];sources:{roleCode:string;scope:Rule}[]}[]}>()
const directory=ref<List<{id:string;displayName:string;enrolled:boolean}>>({items:[]})
const id=computed(()=>String(current.value.id||''))
const editingRole=computed(()=>kind==='role'&&['edit','copy','create'].includes(mode.value))
const selected=computed(()=>current.value as unknown as Node)
const dangerous=computed(()=>mode.value==='delete'||mode.value==='status'&&!!current.value.enabled)
const loaded=ref(false)
const menuVersion=ref('')
const stale=ref('')
let ticket=0
let payload:Row={},method='',url='',etag:string|undefined
function fail(e:unknown) {
  error.value=e instanceof Error?e.message:'请求失败，请核实后重试'
  conflicts.value=e instanceof ApiError?e.conflicts:[]
}
async function people(cursor?:string) {
  try {
    const list=await api<typeof directory.value>('/directory?limit=50'+(cursor?'&cursor='+encodeURIComponent(cursor):''))
    directory.value={items:cursor?[...directory.value.items,...list.items]:list.items,nextCursor:list.nextCursor}
  } catch(e) {fail(e)}
}
async function open(row:Row={},action:Mode='detail') {
  const mine=++ticket
  const remote=!!(row.id && ['role','member','audit'].includes(kind))
  current.value=remote?{id:row.id,name:row.name,displayName:row.displayName}:row
  menuVersion.value=props.version
  stale.value=''
  loaded.value=false
  busy.value=true
  dialog.value?.showModal()
  error.value=''; reason.value=''; conflicts.value=[]; person.value=''; effective.value=undefined
  mode.value=action
  try {
    if(row.id && ['role','member','audit'].includes(kind)) {
      const data=await api<Row>(path+'/'+row.id)
      if(mine!==ticket) return
      current.value=data
    }
    if(kind==='menu'&&row.nodeType==='BUTTON'&&action==='detail'&&hasPermission('sys.permission.read')) {
      const data=await api<List<Row>>('/permissions?code='+encodeURIComponent(String(row.permissionCode)))
      current.value={...row,interfaces:data.items.find(p=>p.code===row.permissionCode)?.interfaces??[]}
    }
    if(kind==='member'&&action==='create') await people()
    if(kind==='member'&&action==='binding') {
      roles.value=(await collect<Role>('/roles')).filter(r=>r.roleType!=='SYSTEM')
      chosen.value=previous.value.map(r=>r.id)
    }
    if(action==='effective') effective.value=await api(path+'/'+id.value+'/effective-permissions')
    name.value=action==='copy'?'':String(current.value.name??'')
    code.value=action==='copy'?'':String(current.value.code??'')
    description.value=String(current.value.description??'')
    if(action==='rules') {
      const nodes=flatten(current.value.tree as Node[])
      for(const n of nodes) {
        if(!n.id&&n.treeKey) n.id=n.treeKey
        if(!n.pageId&&n.pageKey) n.pageId=n.pageKey
      }
    }
    rules.value=JSON.parse(JSON.stringify(current.value.rules??[]))
    loaded.value=true
  } catch(e) {if(mine===ticket) fail(e)}
  finally {if(mine===ticket) busy.value=false}
}
defineExpose({open})
const scopeText=(r:Rule)=>r.scopeType+(r.scopeTarget?' / '+r.scopeTarget:'')
const ruleNames=(list:Rule[])=>list.map(r=>r.permissionCode+' ['+scopeText(r)+']')
function prepare() {
  if (saving.value || busy.value || !writing.value || !loaded.value) return
  error.value=''
  if(!reason.value.trim()){error.value='请填写操作原因';return}
  const create=mode.value==='create'||mode.value==='copy'
  method=create?'POST':mode.value==='delete'?'DELETE':'PATCH'
  url=create?path:path+'/'+id.value
  etag=kind==='menu'?menuVersion.value:create?undefined:String(current.value.version)
  payload={reason:reason.value.trim()}
  let note=''
  if(mode.value==='status') {
    payload.enabled=current.value.pendingEnabled??!current.value.enabled
    if(kind==='member') url+='/status'
    note=current.value.pendingEnabled!=null?'核对中心确认结果，继续完成'+(payload.enabled?'启用':'停用'):payload.enabled?'启用后按当前绑定生效':kind==='member'?'停用后保留角色绑定':'停用影响 '+current.value.memberCount+' 名成员'
  } else if(mode.value==='delete') {
    note=kind==='role'?'仅可删除已停用、无绑定且无规则的角色':current.value.adminOnly?'移除按钮后管理员固定权限仍保留':'删除前将检查引用'
  } else if(kind==='member'&&create) {
    payload.userId=person.value
    note='添加中心用户 '+person.value
  } else if(mode.value==='binding') {
    method='PUT';url+='/roles'
    const picked=roles.value.filter(r=>chosen.value.includes(r.id))
    payload.roles=picked.map(r=>({id:r.id,version:r.version}))
    note=difference(previous.value.map(r=>r.code),picked.map(r=>r.code))
  } else if(mode.value==='rules') {
    method='PUT';url+='/rules'
    payload.rules=rules.value
    note=(current.value.code==='DEFAULT'?'影响所有初始角色成员。':'')+difference(ruleNames(current.value.rules as Rule[]),ruleNames(rules.value))
  } else if(editingRole.value) {
    Object.assign(payload,{name:name.value,description:description.value})
    if(create) payload.code=code.value
    if(mode.value==='copy') Object.assign(payload,{sourceId:id.value,sourceVersion:current.value.version})
    note=(mode.value==='copy'?'创建停用副本，不复制成员。\n':'')+code.value+' · '+name.value
  } else if(kind==='menu') {
    if(!menu.value||menu.value.missing) {error.value='暂无可用页面';return}
    Object.assign(payload,menu.value.data())
    note=Object.entries(payload).filter(([k])=>k!=='reason').map(([k,v])=>(labels[k]||k)+'　'+(k===attributes[kind]?lookup(fields[kind],v)?.label??String(v):format(k,v))).join('\n')
    if (payload.permissionCode) {
      const page=flatten(props.nodes).find(p=>p.id===payload.pageId)
      note+='\n所属页面　'+page?.name
      if(['sys.member.add','sys.member.status','sys.member.grant','sys.role.write','sys.role.grant','sys.menu.write','sys.dictionary.write'].includes(String(payload.permissionCode)))
        note+='\n恢复内置节点，管理员专用限制不变'
    }
  }
  summary.value=[stale.value,String(current.value.name??current.value.displayName??id.value),note,'原因　'+reason.value].filter(Boolean).join('\n')
  confirmation.value?.showModal()
}
async function submit() {
  if(saving.value||!loaded.value) return
  saving.value=true
  try {
    await api(url,method,payload,etag)
    confirmation.value?.close()
    dialog.value?.close()
    emit('saved')
  } catch(e) {
    confirmation.value?.close()
    fail(e)
    if(mode.value==='status'&&kind==='member') {
      loaded.value=false
      emit('reload')
      error.value+='。请关闭并重新查看成员状态，若仍待确认，请核对后继续。'
    } else if(e instanceof ApiError && e.status===412) {
      try {
        if(kind==='menu') {
          const latest=await api<{version:string;items:Node[]}>('/menus')
          const changed=flatten(latest.items).find(n=>n.id===id.value)
          if (id.value && !changed) {loaded.value=false;error.value='该菜单已移除，请关闭后重新读取'}
          else {
            menuVersion.value=latest.version
            stale.value=changed?'最新菜单　'+changed.name+' · 排序 '+changed.sortNo+' · '+format('visible',changed.visible):'菜单已更新，请核对所属页面和上级目录'
            error.value+='。'+stale.value
          }
          emit('reload')
        } else {
          const latest=await api<Row>(path+'/'+id.value)
          if(mode.value==='binding') roles.value=(await collect<Role>('/roles')).filter(r=>r.roleType!=='SYSTEM')
          current.value=latest
          stale.value='最新版本　'+latest.version+' · '+(latest.name||latest.id)+' · '+format('enabled',latest.enabled)
          error.value+='。已重读，下一步将按最新记录重新对比。'
        }
      } catch {loaded.value=false;error.value='无法重读最新记录，请关闭并重新打开'}
    } else if(!(e instanceof ApiError)||e.status>=500) error.value+='。请核实是否已生效，不会自动重新提交。'
    await nextTick()
    dialog.value?.querySelector<HTMLElement>('[role=alert]')?.focus()
  } finally {saving.value=false}
}
function close() {
  if(!saving.value) dialog.value?.close()
}
function reset() {
  ticket++
  current.value={}; reason.value=''; mode.value='detail';roles.value=[];rules.value=[];directory.value={items:[]}
}
</script>

<template>
  <dialog ref="dialog" aria-labelledby="editor-title" @close="reset" @cancel="saving&&$event.preventDefault()">
    <form @submit.prevent="prepare">
      <div class="actions"><h2 id="editor-title">{{titles[mode]}} {{current.name||current.displayName}}</h2>
        <button type="button" class="text" aria-label="关闭" :disabled="saving" @click="close">关闭</button></div>
      <p v-if="busy">加载中…</p>
      <template v-else-if="loaded">
        <div class="actions" v-if="kind==='member'&&id">
          <button type="button" @click="open(current)">基本信息</button>
          <button type="button" v-if="current.pendingEnabled==null&&canWrite('member.grant')" @click="open(current,'binding')">附加角色</button>
          <button type="button" v-if="hasRole('ADMIN')" @click="open(current,'effective')">有效权限</button>
        </div>
        <p v-if="kind==='member'&&id&&current.pendingEnabled!=null" role="status">等待确认{{current.pendingEnabled?'启用':'停用'}}，暂不能调整附加角色。</p>
        <p v-if="mode==='binding'">系统角色　{{current.systemRole?format('systemRole',current.systemRole):'未获授权'}}（认证中心维护，只读）</p>
        <p v-if="mode==='rules'&&current.code==='DEFAULT'">首页、个人信息始终保留。调整规则会影响所有使用初始角色的成员。</p>
        <p v-if="mode==='rules'&&current.code==='ADMIN'">自动拥有当前系统全部已启用权限及全部数据范围。</p>
        <template v-if="mode==='detail'">
          <dl><template v-for="(v,k) in current" :key="k">
            <template v-if="labels[k]"><dt>{{labels[k]}}</dt><dd><DictTag v-if="k===attributes[kind]" :option="lookup(fields[kind],v)" :value="String(v)" show-state/><template v-else>{{format(k,v)}}</template></dd></template>
          </template>
            <template v-if="kind==='member'&&hasRole('ADMIN')&&current.systemRole==null"><dt>系统角色</dt><dd>未获授权</dd></template>
          </dl>
          <p v-if="kind==='member'&&!context?.directory">未开通目录</p>
          <div v-if="kind==='member'">
            <h3>附加角色</h3><p v-for="r in previous" :key="r.id">{{r.name}} · {{format('enabled',r.enabled)}}</p>
          </div>
          <div class="actions">
            <template v-if="kind==='role'&&current.roleType==='CUSTOM'&&canWrite('role.write')">
              <button type="button" @click="open(current,'edit')">编辑</button>
              <button type="button" @click="open(current,'copy')">复制</button>
              <button type="button" class="remove" @click="open(current,'delete')">删除</button>
            </template>
            <button type="button" v-if="kind==='member'&&canWrite('member.status')||kind==='role'&&current.roleType==='CUSTOM'&&canWrite('role.write')" @click="open(current,'status')">{{current.pendingEnabled!=null?'核对并继续'+(current.pendingEnabled?'启用':'停用'):current.enabled?'停用':'启用'}}</button>
          </div>
        </template>
        <template v-if="mode==='effective'&&effective">
          <small>{{effective.visibility}} · {{format('createdAt',effective.computedAt)}}</small>
          <p v-if="!effective.permissions.length">暂无有效权限</p>
          <div v-for="p in effective.permissions" :key="p.permissionCode"><strong>{{p.permissionCode}}</strong>
            <p>合并范围　{{p.scopes.map(scopeText).join('、')}}</p>
            <small v-for="s in p.sources" :key="s.roleCode+scopeText(s.scope)">{{s.roleCode}} · {{scopeText(s.scope)}}　</small>
          </div>
        </template>
        <template v-if="mode==='create'&&kind==='member'">
          <label>中心用户<select v-model="person" required><option value="">选择用户</option>
            <option v-for="p in directory.items" :key="p.id" :value="p.id" :disabled="p.enrolled">{{p.enrolled?'已建档':'待首登'}} · {{p.displayName}} · {{p.id}}</option>
          </select></label>
          <button v-if="directory.nextCursor" type="button" @click="people(directory.nextCursor)">加载更多</button>
        </template>
        <template v-if="mode==='binding'">
          <label class="inline" v-for="r in roles" :key="r.id">
            <input type="checkbox" v-model="chosen" :value="r.id" :disabled="!r.enabled&&!previous.some(p=>p.id===r.id)">
            {{r.name}} · {{r.code}} {{r.enabled?'':'（已停用）'}}
          </label>
        </template>
        <template v-if="editingRole">
          <label>角色名称<input v-model.trim="name" maxlength="80" required></label>
          <label>角色代码<input v-model.trim="code" :disabled="mode==='edit'" pattern="[a-zA-Z][a-zA-Z0-9_\-]{0,63}" required></label>
          <label>说明<textarea v-model="description" maxlength="255"></textarea></label>
        </template>
        <GrantTree v-if="mode==='rules'&&current.tree" :nodes="current.tree as Node[]" v-model="rules" :readonly="locked" />
        <MenuForm ref="menu" v-if="kind==='menu'&&['create','edit'].includes(mode)" :nodes="nodes" :pages="pages" :existing="id?selected:undefined" />
        <label v-if="writing && loaded">操作原因<textarea v-model="reason" rows="3" maxlength="500" placeholder="请勿填写个人资料或凭据" required></textarea></label>
      </template>
      <p v-if="error" role="alert" tabindex="-1">{{error}}</p>
      <div v-for="c in conflicts" :key="c.id">{{c.name}} · {{format('enabled',c.enabled)}}
        <button v-if="c.roleType==='CUSTOM'&&canWrite('role.grant')" type="button" @click="emit('role',c.id)">配置权限</button>
      </div>
      <footer v-if="writing&&!busy&&loaded"><button type="button" @click="close">取消</button>
        <button class="primary" :disabled="saving||menu?.missing">下一步</button></footer>
    </form>
  </dialog>
  <dialog ref="confirmation" class="confirm" aria-labelledby="confirm-title" @cancel="saving&&$event.preventDefault()">
    <form @submit.prevent="submit">
      <h2 id="confirm-title">确认{{titles[mode]}}</h2><div class="preview">{{summary}}</div>
      <footer><button autofocus type="button" :disabled="saving" @click="confirmation?.close()">返回修改</button>
        <button :class="dangerous?'danger':'primary'" :disabled="saving">{{saving?'保存中…':'确认提交'}}</button></footer>
    </form>
  </dialog>
</template>
