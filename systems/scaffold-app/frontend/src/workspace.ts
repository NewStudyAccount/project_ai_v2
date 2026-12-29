import { computed, ref, shallowRef, type Directive } from 'vue'
import { defineStore, storeToRefs } from 'pinia'
import { pinia } from './pinia'
import { clearSession, epoch, token } from './session'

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
export interface Node {
  id: string; name:string; nodeType:'DIRECTORY'|'PAGE'|'BUTTON'; children:Node[]
  sortNo:number; routeKey?:string; icon?:string; visible:boolean; permissionCode?:string
  parentId?:string; pageId?:string; pageKey?:string; treeKey?:string; adminOnly?:boolean; selectable?:boolean; lockedReason?:string; scopes?:string[]
}
export interface Context { memberId:string; permissions:string[]; menus:Node[]; roles:string[]; policyVersion:string; directory:boolean }
const useWorkspaceStore = defineStore('workspace', () => ({
  context: shallowRef<Context>(),
  notice: ref(''),
  tabs: ref<Key[]>([]),
}))
export const { context, notice, tabs } = storeToRefs(useWorkspaceStore(pinia))
export const hasPermission = (code:string) => !!context.value?.permissions.includes(code)
export const hasRole = (code:string) => !!context.value?.roles.includes(code)
export const hasAnyPermission = (codes:string[]) => codes.some(hasPermission)
export const hasAllPermissions = (codes:string[]) => codes.every(hasPermission)
export const canWrite = (code:string) => hasRole('ADMIN') && hasPermission('sys.'+code)
export const permission: Directive<HTMLElement,string> = (el,binding) => { el.hidden = !hasPermission(binding.value) }
export const allowed = (key:string) => key==='ossStorage' ? hasRole('ADMIN') && hasPermission('oss.storage.read')
  : key==='ossFile' ? hasPermission('oss.file.read') : hasPermission('sys.'+key+'.read')
export function routeAccess(name:unknown) {
  if (context.value && name && !allowed(String(name))) return '/denied'
  return true
}
export function flatten(nodes:Node[]):Node[] { return nodes.flatMap(n => [n,...flatten(n.children)]) }
export const navigation = computed(() => flatten(context.value?.menus ?? []).filter(n => n.routeKey && allowed(n.routeKey)))
export const emptyMessage = computed(() => !context.value?.roles.length ? '尚未分配角色'
  : !context.value.permissions.length ? '当前角色没有可用权限' : '当前没有可见菜单')
export const pathFor = (key?:string) => pages.find(p => p.key === key)?.path ?? '/'
const notifications = typeof BroadcastChannel === 'function' ? new BroadcastChannel('scaffold-app.policy') : null
let sequence = 0
let delayUntil = 0

export class ApiError extends Error {
  constructor(public status:number,message:string,public conflicts: {id:string;name:string;roleType:string;enabled:boolean}[] = []) {
    super(message)
  }
}

const localIdFields = new Set(['id','memberId','roleId','parentId','pageId','menuId','actorId','sourceId','defaultItemId','dictId','itemId','storageId','uploaderId','businessId','currentDefaultId'])
function validateIdentifiers(value:unknown,strict:boolean):void {
  if (!value || typeof value !== 'object') return
  for (const [field,item] of Object.entries(value)) {
    if (localIdFields.has(field) && item !== null && item !== undefined) {
      if (typeof item !== 'string' || (strict && !/^[1-9][0-9]{17}$/.test(item))) throw new ApiError(503,'记录标识无效，请刷新后重试')
    }
    validateIdentifiers(item,strict)
  }
}

export async function api<T>(path:string,method='GET',data?:unknown,version?:string,domain:'system'|'oss'='system'):Promise<T> {
  const session = epoch.value
  if (delayUntil > Date.now()) throw new ApiError(429,'请求过于频繁，请在 '+Math.ceil((delayUntil-Date.now())/1000)+' 秒后重试')
  const headers = new Headers({Authorization:'Bearer '+await token()})
  if (version) headers.set('If-Match',domain==='oss'?version:'"'+version+'"')
  const multipart=data instanceof FormData
  if (data && !multipart) headers.set('Content-Type','application/json')
  const res = await fetch('/api/scaffold-app/v1/'+domain+path, {
    method, headers, body:multipart?data:data ? JSON.stringify(data) : undefined,
    signal:AbortSignal.timeout(multipart?185000:domain==='oss' && method!=='GET'?100000:15000),
    credentials:'omit', cache:'no-store', redirect:'error',
  })
  const body = await res.json().catch(() => null)
  if (session !== epoch.value) throw new ApiError(401,'账号已切换')
  const policyVersion=res.headers.get('X-Policy-Version')
  if (policyVersion && context.value && path!=='/me' && method==='GET' && res.ok && BigInt(policyVersion)>BigInt(context.value.policyVersion))
    void refresh()
  if (!res.ok) {
    if (res.status===401) clearSession('登录已失效，请重新登录')
    if (res.status===403 && path!=='/me') void refresh()
    const wait = Number(res.headers.get('Retry-After')) || 60
    if (res.status===429) delayUntil = Date.now()+wait*1000
    const text = res.status===429 ? '请在 '+wait+' 秒后重试' : body?.message || '请求失败，请核实状态后重试'
    throw new ApiError(res.status,text+(body?.traceId?' · '+body.traceId:''),body?.conflicts)
  }
  if (domain==='oss' && res.status===204) return undefined as T
  if (!body) throw new ApiError(503,'响应不完整，请核实结果')
  validateIdentifiers(body,domain==='oss'||path.startsWith('/dictionaries'))
  if(domain==='oss' && body.version!==undefined) {
    const etag=res.headers.get('ETag')
    if(typeof body.version!=='string'||etag!=='"'+body.version+'"') throw new ApiError(503,'版本信息异常，请重新查询')
    body.etag=etag
  }
  return body
}

export async function refresh(broadcast=false) {
  const mine = ++sequence
  try {
    const data = await api<Context>('/me')
    if (mine!==sequence || context.value && BigInt(data.policyVersion)<BigInt(context.value.policyVersion)) return
    context.value=data
    tabs.value=tabs.value.filter(allowed)
    notice.value=''
    if (broadcast) notifications?.postMessage(data.policyVersion)
  } catch (error) {
    if (mine!==sequence) return
    context.value=undefined
    tabs.value=[]
    if (error instanceof ApiError && error.status===403) {
      notice.value='本地访问已被停用，请联系管理员'
    } else notice.value=error instanceof Error?error.message:'暂时无法加载权限'
  }
}
export function policyNotice(value:unknown) {
  if (context.value && typeof value==='string' && /^[0-9]+$/.test(value)
    && BigInt(value)>BigInt(context.value.policyVersion)) return refresh()
}
if (notifications) notifications.onmessage = e => { void policyNotice(e.data) }
window.addEventListener('scaffold-app:leaving',() => {
  sequence++
  tabs.value=[]
  context.value=undefined
  notice.value=''
})
