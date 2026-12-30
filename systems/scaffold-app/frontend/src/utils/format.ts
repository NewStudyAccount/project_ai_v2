export const words:Record<string,string>={
  ACTIVE:'启用',DISABLED:'停用',CODE:'代码登记',MENU:'菜单创建',
  DEFAULT:'初始角色',ADMIN:'系统管理员',MEMBER:'成员',OPERATOR:'运维',ALL:'全部',SELF:'本人',
}
export function format(key:string,value:unknown):string {
  if (value==null || value==='') return '—'
  if (Array.isArray(value)) return value.map(v=>format(key,v?.name??v)).join('、') || '—'
  if (typeof value==='boolean') {
    if (key==='adminOnly') return value?'管理员专用':'可分配'
    if (key==='visible') return value?'显示':'隐藏'
    return value?'启用':'停用'
  }
  if (key==='createdAt') return new Date(String(value)).toLocaleString()
  if (typeof value==='object') return JSON.stringify(value,null,2)
  return ['systemRole','origin','lifecycle','actorSource','scopeType'].includes(key) ? words[String(value)]||String(value) : String(value)
}
