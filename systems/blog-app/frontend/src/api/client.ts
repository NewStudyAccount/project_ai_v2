import { clearSession, epoch, token } from '../stores/session'
import type { Context } from '../types/workspace'
import type { ErrorResponse } from '../types/common'
import { allowed, context, notice, tabs } from '../stores/workspace'

export function queryString(query: Record<string, string | boolean | number | undefined>) {
  const params = new URLSearchParams()
  for (const [key, value] of Object.entries(query)) {
    if (value !== undefined && value !== '') params.set(key, String(value))
  }
  return params.toString()
}

const notifications = typeof BroadcastChannel === 'function' ? new BroadcastChannel('blog-app.policy') : null
let sequence = 0
let delayUntil = 0

export class ApiError extends Error {
  constructor(public status:number,message:string,public conflicts: NonNullable<ErrorResponse['conflicts']> = []) {
    super(message)
  }
}

const localIdFields = new Set(['id','memberId','roleId','parentId','pageId','menuId','actorId','sourceId','defaultItemId','dictId','itemId','storageId','uploaderId','businessId','currentDefaultId','categoryId','tagId','postId','authorId','coverFileId','fileId'])
function validateIdentifiers(value:unknown,strict:boolean):void {
  if (!value || typeof value !== 'object') return
  for (const [field,item] of Object.entries(value)) {
    if (localIdFields.has(field) && item !== null && item !== undefined) {
      if (typeof item !== 'string' || (strict && !/^[1-9][0-9]{17}$/.test(item))) throw new ApiError(503,'记录标识无效，请刷新后重试')
    }
    validateIdentifiers(item,strict)
  }
}

export async function api<T>(path:string,method='GET',data?:unknown,version?:string,domain:'system'|'oss'|'blog'='system'):Promise<T> {
  const session = epoch.value
  if (delayUntil > Date.now()) throw new ApiError(429,'请求过于频繁，请在 '+Math.ceil((delayUntil-Date.now())/1000)+' 秒后重试')
  const headers = new Headers({Authorization:'Bearer '+await token()})
  if (version) headers.set('If-Match',domain==='oss'?version:'"'+version+'"')
  const multipart=data instanceof FormData
  if (data && !multipart) headers.set('Content-Type','application/json')
  const res = await fetch('/api/blog-app/v1/'+domain+path, {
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
    const error: ErrorResponse | null = body
    const text = res.status===429 ? '请在 '+wait+' 秒后重试' : error?.message || '请求失败，请核实状态后重试'
    throw new ApiError(res.status,text+(error?.traceId?' · '+error.traceId:''),error?.conflicts)
  }
  if ((domain==='oss' || domain==='blog') && res.status===204) return undefined as T
  if (!body) throw new ApiError(503,'响应不完整，请核实结果')
  validateIdentifiers(body,domain==='oss'||domain==='blog'||path.startsWith('/dictionaries'))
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
window.addEventListener('blog-app:leaving',() => {
  sequence++
  tabs.value=[]
  context.value=undefined
  notice.value=''
})
