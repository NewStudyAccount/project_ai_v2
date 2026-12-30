export const pages = [
  { key:'member', path:'/system/members', title:'成员管理', help:'查看本地成员，分配角色并核对有效权限。' },
  { key:'role', path:'/system/roles', title:'角色管理', help:'按角色分配页面、操作和数据范围。' },
  { key:'permission', path:'/system/permissions', title:'权限目录', help:'查询权限来源、分配限制和关联接口。' },
  { key:'menu', path:'/system/menus', title:'菜单管理', help:'维护导航结构、注册页面和操作按钮。' },
  { key:'dictionary', path:'/system/dictionaries', title:'数据字典', help:'维护可复用选项，核对业务引用和变更记录。' },
  { key:'home', path:'/home', title:'首页', help:'查看当前系统的可用功能。' },
  { key:'profile', path:'/profile', title:'个人信息', help:'查看本人身份与授权。' },
  { key:'audit', path:'/system/audit', title:'操作审计', help:'按时间、对象和请求标识追溯管理操作。' },
  { key:'ossFile', path:'/oss/files', title:'文件管理', help:'上传、查询和管理公开文件，查看业务引用。' },
  { key:'ossStorage', path:'/oss/storages', title:'存储配置', help:'维护 S3 兼容配置，指定新文件的默认存储。' },
] as const
export type Page = typeof pages[number]
export type Key = Page['key']
export type StandardPage = Exclude<Page,{key:'dictionary'|'home'|'profile'|'ossFile'|'ossStorage'}>
export type StandardKey = StandardPage['key']

export const pathFor = (key?:string) => pages.find(p => p.key === key)?.path ?? '/'
