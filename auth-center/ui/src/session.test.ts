import { beforeEach, afterEach, expect, it, vi } from 'vitest'

const mocks = vi.hoisted(() => ({
  renew: vi.fn(),
  validate: vi.fn(),
  navigate: vi.fn(),
}))
vi.mock('oauth4webapi', () => ({
  clockTolerance: Symbol(), allowInsecureRequests: Symbol(),
  discoveryRequest: vi.fn(),
  processDiscoveryResponse: async (issuer: URL) => ({
    issuer: issuer.origin,
    authorization_endpoint: issuer.origin + '/oauth2/authorize',
    token_endpoint: issuer.origin + '/oauth2/token',
    jwks_uri: issuer.origin + '/oauth2/jwks',
    revocation_endpoint: issuer.origin + '/oauth2/revoke',
  }),
  generateRandomState: () => crypto.randomUUID(),
  generateRandomNonce: () => crypto.randomUUID(),
  generateRandomCodeVerifier: () => crypto.randomUUID(),
  calculatePKCECodeChallenge: async () => crypto.randomUUID(),
  validateAuthResponse: vi.fn(),
  None: vi.fn(),
  authorizationCodeGrantRequest: vi.fn(),
  processAuthorizationCodeResponse: async () => tokens(),
  validateApplicationLevelSignature: mocks.validate,
  getValidatedIdTokenClaims: () => ({ sub: 'sample' }),
  refreshTokenGrantRequest: mocks.renew,
  processRefreshTokenResponse: async () => tokens(),
}))

function tokens() {
  return { access_token: crypto.randomUUID(), refresh_token: crypto.randomUUID(),
    scope: 'openid profile center.api', token_type: 'bearer', expires_in: 60 }
}

beforeEach(async () => {
  vi.resetModules()
  vi.useFakeTimers()
  vi.stubGlobal('crypto', (await import('node:crypto')).webcrypto)
  vi.stubGlobal('location', { origin: 'http://auth.example.test', pathname: '/me', assign: mocks.navigate })
  vi.stubGlobal('BroadcastChannel', undefined)
})
afterEach(() => {
  vi.resetAllMocks()
  vi.unstubAllGlobals()
  vi.useRealTimers()
  sessionStorage.clear()
})

async function begin(path = '/me') {
  const auth = await import('./session')
  await auth.start(path)
  const url = new URL(mocks.navigate.mock.calls[0]![0])
  return { auth, query: new URLSearchParams({ state: url.searchParams.get('state')!, code: crypto.randomUUID() }) }
}

it('回调限制站内路径，授权事务仅消费一次，令牌对不进入存储', async () => {
  const { auth, query } = await begin('//elsewhere.test')
  expect(await auth.complete(query)).toBe('/home')
  expect(mocks.validate).toHaveBeenCalledOnce()
  const oauth = await import('oauth4webapi')
  for (const call of [oauth.discoveryRequest, oauth.authorizationCodeGrantRequest, mocks.validate]) {
    expect(vi.mocked(call).mock.calls[0]?.at(-1)).toMatchObject({ [oauth.allowInsecureRequests]: true })
  }
  expect(auth.signedIn()).toBe(true)
  expect(sessionStorage.length).toBe(0)
  expect(localStorage.length).toBe(0)
  await expect(auth.complete(query)).rejects.toThrow()
})

it('拒绝超时和错误事务，失败后清除临时字段', async () => {
  const { auth, query } = await begin()
  vi.advanceTimersByTime(300000)
  await expect(auth.complete(query)).rejects.toThrow()
  expect(auth.signedIn()).toBe(false)
  expect(sessionStorage.length).toBe(0)
  await auth.start('/me')
  await expect(auth.complete(query)).rejects.toThrow()
  expect(sessionStorage.length).toBe(0)
})

it('多个请求共用一次续期，退出后拒绝迟到的响应', async () => {
  const { auth, query } = await begin()
  await auth.complete(query)
  let resolve!: () => void
  const deferred = { promise: new Promise<void>(done => { resolve = done }) }
  mocks.renew.mockReturnValueOnce(deferred.promise)
  vi.advanceTimersByTime(56000)
  const calls = Promise.allSettled([auth.access(), auth.access()])
  await Promise.resolve()
  expect(mocks.renew).toHaveBeenCalledOnce()
  const oauth = await import('oauth4webapi')
  expect(mocks.renew.mock.calls[0]?.at(-1)).toMatchObject({ [oauth.allowInsecureRequests]: true })
  auth.finish('退出')
  resolve()
  expect((await calls).every(item => item.status === 'rejected')).toBe(true)
  expect(auth.signedIn()).toBe(false)
  expect(mocks.navigate).toHaveBeenCalledOnce()
})

it('续期结果不明时丢弃令牌，重新授权，不重试旧令牌', async () => {
  const { auth, query } = await begin()
  await auth.complete(query)
  mocks.renew.mockRejectedValueOnce(new Error())
  vi.advanceTimersByTime(56000)
  await expect(auth.access()).rejects.toThrow()
  await expect(auth.access()).rejects.toThrow()
  expect(mocks.renew).toHaveBeenCalledOnce()
  const oauth = await import('oauth4webapi')
  expect(mocks.renew.mock.calls[0]?.at(-1)).toMatchObject({ [oauth.allowInsecureRequests]: true })
  expect(mocks.navigate).toHaveBeenCalledTimes(2)
  expect(auth.signedIn()).toBe(false)
})

it('写请求网络失败返回未确认提示且不自动重放', async () => {
  const { auth, query } = await begin()
  await auth.complete(query)
  const fetchSpy = vi.fn().mockRejectedValueOnce(new TypeError('network down'))
  vi.stubGlobal('fetch', fetchSpy)
  const { api } = await import('./api')
  await expect(api('/admin/users/202612270905030042/access/team', 'PUT', { version: 0, role: 'ADMIN' }))
    .rejects.toThrow('操作结果未确认，请先刷新核对')
  expect(fetchSpy).toHaveBeenCalledOnce()
})
