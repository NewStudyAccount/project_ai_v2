import { localDateTime } from '../date'
import { formatValue } from '../format'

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

export const words:Record<string,string>={
  ACTIVE:'启用',DISABLED:'停用',CODE:'代码登记',MENU:'菜单创建',
  DEFAULT:'初始角色',ADMIN:'系统管理员',MEMBER:'成员',OPERATOR:'运维',ALL:'全部',SELF:'本人',
}

export function format(key: string, value: unknown): string {
  if (Array.isArray(value)) return value.map(v => format(key, v?.name ?? v)).join('、') || '—'
  if (typeof value === 'boolean') {
    if (key === 'adminOnly') return value ? '管理员专用' : '可分配'
    if (key === 'visible') return value ? '显示' : '隐藏'
    return value ? '启用' : '停用'
  }
  if (key === 'createdAt' && value != null && value !== '') return localDateTime(String(value))
  const text = formatValue(value)
  return ['systemRole', 'origin', 'lifecycle', 'actorSource', 'scopeType'].includes(key) ? words[text] || text : text
}
