import type { Node } from '../../stores/workspace'

export interface Rule {permissionCode:string; scopeType:string; scopeTarget:string}
export interface Role {
  id:string; code:string; name:string; roleType:string; enabled:boolean; version:string
  description?:string; memberCount:number; rules:Rule[]; tree:Node[]
}
export interface Member {id:string; enabled:boolean; version:string; displayName?:string; roles:Role[]; systemRole?:string; pendingEnabled?:boolean}
export interface Registered {key:string; name:string; icon:string; query:string}
export type Row = Record<string,unknown>

export const labels:Record<string,string>={
  id:'标识',name:'名称',code:'代码',roleType:'角色类型',enabled:'状态',memberCount:'成员数',description:'说明',
  displayName:'姓名',roles:'附加角色',systemRole:'系统角色',pendingEnabled:'待确认状态',version:'版本',origin:'来源',adminOnly:'分配限制',lifecycle:'状态',
  sensitivity:'风险等级',menuId:'菜单节点',interfaces:'关联接口',routeKey:'所属页面',scopes:'支持范围',
  actorId:'操作者 ID',actorName:'操作者',actorSource:'操作来源',moduleCode:'模块',targetId:'目标 ID',
  targetType:'目标类型',actionCode:'操作',requestId:'请求标识',outcome:'结果',reason:'原因',
  createdAt:'操作时间',detail:'变更差异',nodeType:'类型',sortNo:'排序',visible:'导航显示',icon:'图标',
  permissionCode:'权限码',pageId:'所属页面 ID',parentId:'上级目录',owner:'页面',roleId:'角色 ID',
  from:'起始时间',to:'结束时间',userId:'中心用户',before:'变更前',after:'变更后',
}

export const scoped=(code:string):Rule=>({permissionCode:code,scopeType:'ALL',scopeTarget:''})
export function difference(previous:string[],current:string[]) {
  const added=current.filter(k=>!previous.includes(k))
  const removed=previous.filter(k=>!current.includes(k))
  return [added.length?'新增　'+added.join('、'):'',removed.length?'移除　'+removed.join('、'):''].filter(Boolean).join('\n')||'无变化'
}
