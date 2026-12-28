import * as oauth from 'oauth4webapi'
import { ref } from 'vue'
import { getLoginToken } from './features/account/api'

const origin = location.origin
const callback = origin + '/oauth/callback'
const client: oauth.Client = {
  client_id: import.meta.env.VITE_CENTER_CLIENT_ID || 'center-web',
  id_token_signed_response_alg: 'RS256',
  [oauth.clockTolerance]: 0,
}
const prefix = 'ac.oidc.'
const channel = typeof BroadcastChannel === 'function' ? new BroadcastChannel('ac.logout') : null
export const ended = ref('')
let epoch = 0
let pair: { access: string; refresh: string; expires: number; sub: string } | undefined
let pending: Promise<string> | undefined
let timer: number | undefined
let metadata: oauth.AuthorizationServer | undefined

interface Flow {
  state: string
  nonce: string
  verifier: string
  target: string
  created: number
}

function options() {
  return { signal: AbortSignal.timeout(10000), [oauth.allowInsecureRequests]: true }
}

async function discover() {
  if (!origin.startsWith('http://')) throw new Error('请通过已登记的 HTTP 入口登录。')
  if (!globalThis.crypto?.subtle) throw new Error('当前浏览器环境不支持 Web Crypto，请使用本机 localhost 入口。')
  if (metadata) return metadata
  const issuer = new URL(origin)
  const result = await oauth.processDiscoveryResponse(issuer, await oauth.discoveryRequest(issuer, options()))
  if (result.authorization_endpoint !== origin + '/oauth2/authorize' ||
      result.token_endpoint !== origin + '/oauth2/token' ||
      result.jwks_uri !== origin + '/oauth2/jwks' ||
      result.revocation_endpoint !== origin + '/oauth2/revoke') throw new Error('认证服务地址不匹配。')
  metadata = result
  return result
}

function safePath(value: string) {
  return /^\/(home|me(\/sessions)?|admin\/(users(\/[\w-]+\/(access|sessions))?|systems|clients|audit))$/.test(value)
    ? value : '/home'
}

export async function start(target: string) {
  const generation = epoch
  const as = await discover()
  const state = oauth.generateRandomState()
  const nonce = oauth.generateRandomNonce()
  const verifier = oauth.generateRandomCodeVerifier()
  const challenge = await oauth.calculatePKCECodeChallenge(verifier)
  if (generation !== epoch) return
  for (const key of Object.keys(sessionStorage)) if (key.startsWith(prefix)) sessionStorage.removeItem(key)
  const flow: Flow = { state, nonce, verifier, target: safePath(target), created: Date.now() }
  sessionStorage.setItem(prefix + state, JSON.stringify(flow))
  const query = new URLSearchParams({
    client_id: client.client_id, redirect_uri: callback, response_type: 'code',
    scope: 'openid profile center.api center.admin', state, nonce,
    code_challenge_method: 'S256', code_challenge: challenge,
  })
  location.assign(as.authorization_endpoint + '?' + query)
}

function install(tokens: oauth.TokenEndpointResponse, generation: number, sub: string) {
  if (generation !== epoch || !tokens.refresh_token || !tokens.expires_in || tokens.token_type.toLowerCase() !== 'bearer'
      || !tokens.scope?.split(' ').includes('center.api')) throw new Error('无法确认登录状态。')
  const lifetime = tokens.expires_in * 1000
  pair = { access: tokens.access_token, refresh: tokens.refresh_token, expires: Date.now() + lifetime, sub }
  clearTimeout(timer)
  if (lifetime > 60000) timer = window.setTimeout(() => void renew().catch(() => undefined), lifetime - 45000)
  return pair.access
}

export async function complete(query: URLSearchParams) {
  const generation = epoch
  const key = prefix + query.get('state')
  const saved = sessionStorage.getItem(key)
  for (const item of Object.keys(sessionStorage)) if (item.startsWith(prefix)) sessionStorage.removeItem(item)
  if (!saved || query.getAll('state').length !== 1 || query.getAll('code').length !== 1) throw new Error('授权未完成。')
  const flow: Flow = JSON.parse(saved)
  if (Date.now() - flow.created >= 300000 || flow.created > Date.now()) throw new Error('授权请求已过期。')
  const as = await discover()
  const validated = oauth.validateAuthResponse(as, client, query, flow.state)
  const response = await oauth.authorizationCodeGrantRequest(as, client, oauth.None(), validated, callback, flow.verifier, options())
  const tokens = await oauth.processAuthorizationCodeResponse(as, client, response, {
    expectedNonce: flow.nonce, requireIdToken: true,
  })
  await oauth.validateApplicationLevelSignature(as, response, options())
  const claims = oauth.getValidatedIdTokenClaims(tokens)
  if (!claims?.sub) throw new Error('身份校验失败。')
  install(tokens, generation, claims.sub)
  return safePath(flow.target)
}

export function clearLocal() {
  epoch++
  clearTimeout(timer)
  pair = undefined
  pending = undefined
}

export function finish(message: string, broadcast = false) {
  clearLocal()
  ended.value = message
  if (broadcast) channel?.postMessage('logout')
}
if (channel) channel.onmessage = event => {
  if (event.data === 'logout') finish('当前浏览器已退出，请重新登录。')
}

function renew() {
  if (pending) return pending
  const current = pair
  if (!current) return Promise.reject(new Error('请重新登录。'))
  const generation = epoch
  pending = (async () => {
    try {
      const as = await discover()
      const response = await oauth.refreshTokenGrantRequest(as, client, oauth.None(), current.refresh, options())
      const tokens = await oauth.processRefreshTokenResponse(as, client, response)
      return install(tokens, generation, current.sub)
    } catch {
      if (generation === epoch) {
        finish('续期未确认，请重新授权。')
        try { await start(location.pathname) } catch { /* 已显示手动重新进入的入口 */ }
      }
      throw new Error('续期未确认。')
    } finally {
      if (generation === epoch) pending = undefined
    }
  })()
  return pending
}

export async function access() {
  if (!pair) throw new Error('请重新登录。')
  if (pending || pair.expires <= Date.now() + 5000) return renew()
  return pair.access
}

export function signedIn() { return !!pair }
export function subject() { return pair?.sub }
export function generation() { return epoch }

export async function signOut() {
  const token = await getLoginToken()
  const response = await fetch('/api/v1/logout', {
    method: 'POST', headers: { 'X-CSRF-TOKEN': token }, redirect: 'error', mode: 'same-origin', signal: AbortSignal.timeout(10000),
  })
  if (response.status !== 204) throw new Error('退出未确认，请重试。')
  finish('当前浏览器已退出。', true)
}
