export class AccountRequestError extends Error {
  constructor(message: string, readonly retryAfter = 0) {
    super(message)
  }
}

async function request(path: string, options: RequestInit = {}): Promise<Response> {
  let response: Response
  try {
    response = await fetch(path, {
      ...options,
      cache: 'no-store',
      mode: 'same-origin',
      redirect: 'error',
      signal: AbortSignal.timeout(10000),
    })
  } catch {
    throw new AccountRequestError('未收到服务响应，请确认网络及操作结果后再试。')
  }
  if (response.ok) return response
  if (response.status === 429) {
    const wait = Number(response.headers.get('Retry-After'))
    throw new AccountRequestError('操作过于频繁，请稍后重试。', Number.isSafeInteger(wait) && wait > 0 ? wait : 0)
  }
  if (response.status === 403) {
    throw new AccountRequestError('无权操作或请求来源不合法，请从认证中心重新进入。')
  }
  if (response.status === 400) {
    throw new AccountRequestError('请检查账号、一次性码和新密码。')
  }
  const data: unknown = await response.json().catch(() => null)
  const trace = data && typeof data === 'object' && 'traceId' in data && typeof data.traceId === 'string'
    ? ' 追踪号 ' + data.traceId : ''
  throw new AccountRequestError('服务暂不可用，请稍后重试。' + trace)
}

export async function getLoginToken(): Promise<string> {
  const response = await request('/api/v1/csrf')
  const data: unknown = await response.json()
  if (!data || typeof data !== 'object' || !('token' in data) || typeof data.token !== 'string' || !data.token) {
    throw new AccountRequestError('无法准备登录，请重试。')
  }
  return data.token
}

export interface ActivationInput {
  username: string
  code: string
  newPassword: string
}

export async function activateAccount(input: ActivationInput): Promise<void> {
  const result = await request('/api/v1/activate', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(input),
  })
  if (result.status !== 204) throw new AccountRequestError('无法确认设置结果，请尝试重新登录。')
}
