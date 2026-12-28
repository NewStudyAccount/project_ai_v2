import { access, finish, generation } from './session'

export const PASSWORD_MIN = 8
export const PASSWORD_MAX = 128
export const PASSWORD_HINT = `请输入 ${PASSWORD_MIN} 至 ${PASSWORD_MAX} 个字符，允许空格和粘贴。`

export function passwordLengthError(password: string): string {
  const length = Array.from(password).length
  if (length < PASSWORD_MIN || length > PASSWORD_MAX) {
    return `密码长度需为 ${PASSWORD_MIN} 至 ${PASSWORD_MAX} 个字符。`
  }
  if (!password.trim()) {
    return '密码不能全部为空白字符。'
  }
  return ''
}

export interface User {
  id: string
  username: string
  displayName: string
  status: 'ACTIVE' | 'DISABLED'
  isAdmin: boolean
  version: number
  avatarUrl: string | null
  phone: string | null
  email: string | null
}
export interface AdminUser extends User {
  grantedSystemCount: number
  activeSessionCount: number
}
export interface UserSummary {
  total: number
  active: number
  disabled: number
  activeSessions: number
  enabledSystems: number
}
export interface UserPage extends Page<AdminUser> {
  summary: UserSummary
}
export interface UserCreated {
  user: User
  initialPassword?: string
}
export interface AdminPasswordResult {
  version: number
  generatedPassword?: string
}
export interface Entry { systemKey: string; name: string; entryUrl: string; status: 'ENABLED' | 'DISABLED' }
export interface Site extends Entry { initialized: boolean; id: string; version: number }
export interface Me { user: User; systems: (Entry & {role: SystemRole; implicit:boolean})[] }
export type SystemRole = 'ADMIN' | 'DEFAULT'
export interface Grant { role: SystemRole | null; implicit: boolean; system: Entry; granted: boolean; version: number }
export interface Device {
  sessionId: string; deviceLabel: string; createdAt: string; lastSeenAt: string; expiresAt: string; current: boolean
}
export interface Client {
  id: string; systemId: string; purpose: 'SYSTEM_SPA' | 'RESOURCE_SERVER'; clientId: string
  redirectUris: string[]; scopes: string[]; directoryEnabled: boolean; status: Entry['status']; version: number
}
export interface Event {
  eventId: string; occurredAt: string; actorUserId: string | null; actorType: string; actorRef: string | null
  targetType: string | null; targetId: string | null; action: string; result: string; traceId: string
  safeDetails?: Record<string, unknown> | null
}
export interface Page<T> { items: T[]; nextCursor?: string }

export class ApiError extends Error {
  constructor(message: string, readonly status: number, readonly wait = 0) { super(message) }
}

// 在响应边界拒绝已经被 JSON 数字解析器舍入的标识，不能再用 String(value) 补救。
const recordFields = new Set(['id', 'userId', 'systemId', 'sessionId', 'eventId', 'actorUserId'])
function validateIdentifiers(value: unknown): void {
  if (!value || typeof value !== 'object') return
  for (const [field, item] of Object.entries(value)) {
    if (recordFields.has(field) && !(field === 'actorUserId' && item === null)
        && (typeof item !== 'string' || !/^[1-9][0-9]{17}$/.test(item))) {
      throw new ApiError('记录标识无效，请刷新后重试。', 0)
    }
    validateIdentifiers(item)
  }
}

export async function api<T>(path: string, method = 'GET', body?: object): Promise<T> {
  const version = generation()
  const token = await access()
  const headers = new Headers({ Authorization: 'Bearer ' + token })
  if (body) headers.set('Content-Type', 'application/json')
  let res: Response
  try {
    res = await fetch('/api/v1' + path, {
      method, headers, mode: 'same-origin', credentials: 'omit', cache: 'no-store', redirect: 'error',
      signal: AbortSignal.timeout(10000), ...(body ? { body: JSON.stringify(body) } : {}),
    })
  } catch {
    throw new ApiError(method === 'GET' ? '读取失败，请重试。' : '操作结果未确认，请先刷新核对。', 0)
  }
  const data = res.status === 204 ? undefined : await res.json().catch(() => null)
  if (generation() !== version) throw new ApiError('登录已结束。', 401)
  if (res.status === 401) finish('身份已失效，请重新登录。')
  if (!res.ok || data === null) {
    const trace = data?.traceId ? ' 追踪号 ' + data.traceId : ''
    throw new ApiError((data?.message || '服务暂不可用。') + trace, res.status, Number(res.headers.get('Retry-After')) || 0)
  }
  validateIdentifiers(data)
  return data as T
}

export function message(error: unknown) {
  return error instanceof Error ? error.message : '请求失败，请重试。'
}
