import * as oidc from 'oauth4webapi'
import { defineStore, storeToRefs } from 'pinia'
import { ref } from 'vue'
import { pinia } from './pinia'

export const issuer = import.meta.env.VITE_ISSUER || 'http://localhost:8443'
const client: oidc.Client = { client_id: 'scaffold-app-web', id_token_signed_response_alg: 'RS256', [oidc.clockTolerance]: 0 }
const callback = location.origin + '/oauth/callback'
const storageKey = 'scaffold-app.oidc'
const apiScope = 'scaffold-app.api'
const channel = typeof BroadcastChannel === 'function' ? new BroadcastChannel('scaffold-app.session') : null
const options = () => ({ signal: AbortSignal.timeout(10000), [oidc.allowInsecureRequests]: true })

function checkOrigin() {
  const url = new URL(issuer)
  if (location.protocol !== 'http:' || url.protocol !== 'http:' || url.origin !== issuer || url.port === '0')
    throw Error('请检查 HTTP 入口和认证中心发行方配置')
  return url
}
let metadata: oidc.AuthorizationServer | undefined
let pair: { access: string; refresh: string; expires: number; sub: string } | undefined
let renewal: Promise<string> | undefined
export const epoch = ref(0)

const useSessionStore = defineStore('session', () => ({
  profile: ref(''),
  ended: ref(''),
  accessDenied: ref(false),
  restoring: ref(true),
}))
export const { profile, ended, accessDenied, restoring } = storeToRefs(useSessionStore(pinia))

async function discover() {
  const url = checkOrigin()
  if (!globalThis.crypto?.subtle) throw Error('当前浏览器环境不支持 Web Crypto，请使用本机 localhost 入口。')
  if (metadata) return metadata
  const m = await oidc.processDiscoveryResponse(url, await oidc.discoveryRequest(url, options()))
  if (m.authorization_endpoint !== issuer + '/oauth2/authorize' || m.token_endpoint !== issuer + '/oauth2/token'
    || m.jwks_uri !== issuer + '/oauth2/jwks' || m.userinfo_endpoint !== issuer + '/userinfo'
    || m.revocation_endpoint !== issuer + '/oauth2/revoke') throw Error('认证服务配置不匹配')
  metadata = m
  return m
}

export async function login(target = location.pathname) {
  accessDenied.value = false
  const generation = epoch.value
  const m = await discover()
  const state = oidc.generateRandomState(), nonce = oidc.generateRandomNonce()
  const verifier = oidc.generateRandomCodeVerifier()
  const scope = 'openid profile ' + apiScope + (import.meta.env.VITE_DIRECTORY === 'true' ? ' directory.read' : '')
  const params = new URLSearchParams({
    client_id: client.client_id, redirect_uri: callback, response_type: 'code', scope, state, nonce,
    code_challenge: await oidc.calculatePKCECodeChallenge(verifier), code_challenge_method:'S256',
  })
  if (epoch.value !== generation) return
  sessionStorage.setItem(storageKey, JSON.stringify({ state, nonce, verifier, created: Date.now(), target }))
  location.assign(m.authorization_endpoint + '?' + params)
}

function install(tokens: oidc.TokenEndpointResponse, generation: number, sub: string) {
  if (epoch.value !== generation || !tokens.refresh_token || !tokens.expires_in
    || !tokens.scope?.split(' ').includes(apiScope) || tokens.token_type.toLowerCase() !== 'bearer')
    throw Error('无法确认当前授权')
  pair = { access: tokens.access_token, refresh: tokens.refresh_token, expires: Date.now() + tokens.expires_in*1000, sub }
  return pair.access
}

export async function complete(query: URLSearchParams) {
  const generation = epoch.value
  const raw = sessionStorage.getItem(storageKey)
  sessionStorage.removeItem(storageKey)
  if (query.get('error') === 'access_denied') {
    accessDenied.value = true
    throw Error('当前账号未获准进入本系统，请退出后切换已授权账号。')
  }
  if (!raw || query.getAll('state').length !== 1 || query.getAll('code').length !== 1) throw Error('授权未完成')
  const flow = JSON.parse(raw)
  if (query.get('state') !== flow.state || flow.created > Date.now() || Date.now()-flow.created >= 300000)
    throw Error('授权请求已失效')
  const m = await discover()
  const auth = oidc.validateAuthResponse(m, client, query, flow.state)
  const res = await oidc.authorizationCodeGrantRequest(m,client,oidc.None(),auth,callback,flow.verifier,options())
  const tokens = await oidc.processAuthorizationCodeResponse(m,client,res,{expectedNonce:flow.nonce,requireIdToken:true})
  await oidc.validateApplicationLevelSignature(m,res,options())
  const sub = oidc.getValidatedIdTokenClaims(tokens)?.sub
  if (!sub) throw Error('无法确认登录主体')
  const info = await oidc.processUserInfoResponse(m,client,sub,await oidc.userInfoRequest(m,client,tokens.access_token,options()))
  if (info.sub !== sub) throw Error('用户资料不匹配')
  install(tokens,generation,sub)
  profile.value = String(info.name || info.preferred_username || sub)
  accessDenied.value = false
  ended.value = ''
  return /^(\/home|\/profile|\/system\/[a-z-]+)$/.test(flow.target) ? flow.target : '/'
}

export function clearSession(message: string) {
  window.dispatchEvent(new Event('scaffold-app:leaving'))
  epoch.value++
  pair = undefined
  renewal = undefined
  profile.value = ''
  sessionStorage.removeItem(storageKey)
  ended.value = message
  restoring.value = false
}

export async function token() {
  if (renewal) return renewal
  if (!pair) throw Error('请重新登录')
  const current = pair
  if (current.expires > Date.now()+15000) return current.access
  const generation = epoch.value
  renewal = (async () => {
    try {
      const m = await discover()
      const res = await oidc.refreshTokenGrantRequest(m,client,oidc.None(),current.refresh,options())
      const next = await oidc.processRefreshTokenResponse(m,client,res)
      if (next.id_token) {
        await oidc.validateApplicationLevelSignature(m,res,options())
        if (oidc.getValidatedIdTokenClaims(next)?.sub !== current.sub) throw Error('身份变化')
      }
      return install(next,generation,current.sub)
    } catch {
      if (generation === epoch.value) clearSession('续期未确认，请重新登录')
      throw Error('续期未确认')
    } finally {
      if (epoch.value === generation) renewal = undefined
    }
  })()
  return renewal
}

export async function logout(all: boolean) {
  const active = pair
  let message = '已退出本系统'
  try {
    if (active) {
      const m = await discover()
      const res = await oidc.revocationRequest(m,client,oidc.None(),active.refresh,options())
      await oidc.processRevocationResponse(res)
    }
  } catch { message = '已清理本地会话，中心撤销未确认。请在认证中心检查会话。' }
  clearSession(message)
  channel?.postMessage('logout')
  if (all) location.assign(checkOrigin().origin + '/sign-out')
}
if (channel) channel.onmessage = event => {
  if (event.data === 'logout') clearSession('其他标签页已退出')
}
