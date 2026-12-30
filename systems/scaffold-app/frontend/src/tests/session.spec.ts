import { afterEach,beforeEach,it,expect,vi } from 'vitest'
import * as oauth from 'oauth4webapi'
import { accessDenied, clearSession,complete,ended,profile,token,login,logout } from '../stores/session'

vi.mock('oauth4webapi',()=>({
  allowInsecureRequests:Symbol(),clockTolerance:Symbol(),None:vi.fn(),discoveryRequest:vi.fn(),processDiscoveryResponse:vi.fn(async ()=>({
    authorization_endpoint:'http://localhost:8443/oauth2/authorize',token_endpoint:'http://localhost:8443/oauth2/token',
    userinfo_endpoint:'http://localhost:8443/userinfo',jwks_uri:'http://localhost:8443/oauth2/jwks',
    revocation_endpoint:'http://localhost:8443/oauth2/revoke',
  })),
  generateRandomState:()=> 'state',generateRandomNonce:()=> 'nonce',
  generateRandomCodeVerifier:()=> 'verifier',calculatePKCECodeChallenge:vi.fn(async()=> 'challenge'),
  revocationRequest:vi.fn(),processRevocationResponse:vi.fn(),
  validateAuthResponse:vi.fn(),authorizationCodeGrantRequest:vi.fn(),processAuthorizationCodeResponse:vi.fn(),
  validateApplicationLevelSignature:vi.fn(),getValidatedIdTokenClaims:()=>({sub:'one'}),
  userInfoRequest:vi.fn(),processUserInfoResponse:vi.fn(),refreshTokenGrantRequest:vi.fn(),
}))
const params=new URLSearchParams({state:'only',code:'code'})
beforeEach(async ()=>{
  vi.stubGlobal('crypto', (await import('node:crypto')).webcrypto)
  sessionStorage.setItem('scaffold-app.oidc',JSON.stringify({state:'only',nonce:'nonce',created:Date.now(),target:'/system/menus'}))
  vi.mocked(oauth.processAuthorizationCodeResponse).mockResolvedValue({access_token:'memory',refresh_token:'once',token_type:'bearer',
    scope:'scaffold-app.api',expires_in:1})
  vi.mocked(oauth.processUserInfoResponse).mockResolvedValue({sub:'one',name:'合成'})
})
afterEach(()=>{vi.unstubAllGlobals();clearSession('');vi.clearAllMocks()})
it('拒绝错误的 state，事务只用一次',async()=>{
  await expect(complete(new URLSearchParams('code=x&state=wrong'))).rejects.toThrow()
  await expect(complete(params)).rejects.toThrow()
  expect(oauth.authorizationCodeGrantRequest).not.toHaveBeenCalled()
})
it('发现地址不匹配时不向意外端点换码',async()=>{
  vi.mocked(oauth.processDiscoveryResponse).mockResolvedValueOnce({
    issuer:'http://localhost:8443',authorization_endpoint:'http://localhost:8443/oauth2/authorize',
    token_endpoint:'http://other.test/oauth2/token',
  })
  await expect(complete(params)).rejects.toThrow('配置不匹配')
  expect(oauth.authorizationCodeGrantRequest).not.toHaveBeenCalled()
})
it('签名失败不安装令牌',async()=>{
  vi.mocked(oauth.validateApplicationLevelSignature).mockRejectedValueOnce(Error('signature'))
  await expect(complete(params)).rejects.toThrow('signature')
  await expect(token()).rejects.toThrow()
})
it('资料主体不一致',async()=>{
  vi.mocked(oauth.processUserInfoResponse).mockResolvedValueOnce({sub:'two'})
  await expect(complete(params)).rejects.toThrow('不匹配')
  expect(profile.value).toBe('')
})
it('要求 nonce，串行轮换，超时不重复提交，清理缓存',async()=>{
  expect(await complete(params)).toBe('/system/menus')
  expect(oauth.processAuthorizationCodeResponse).toHaveBeenCalledWith(expect.anything(),expect.anything(),undefined,
    {expectedNonce:'nonce',requireIdToken:true})
  for (const call of [oauth.authorizationCodeGrantRequest,oauth.validateApplicationLevelSignature,oauth.userInfoRequest]) {
    expect(vi.mocked(call).mock.calls[0]?.at(-1)).toMatchObject({[oauth.allowInsecureRequests]:true})
  }
  expect(sessionStorage.length).toBe(0)
  vi.mocked(oauth.refreshTokenGrantRequest).mockRejectedValueOnce(Error('timeout'))
  await Promise.allSettled([token(),token()])
  expect(oauth.refreshTokenGrantRequest).toHaveBeenCalledTimes(1)
  expect(profile.value).toBe('')
  expect(ended.value).toContain('续期')
})
it('中心返回 access_denied 时给出明确提示并标记需退出切号',async()=>{
  await expect(complete(new URLSearchParams('error=access_denied&state=only')))
    .rejects.toThrow('当前账号未获准进入本系统，请退出后切换已授权账号。')
  expect(accessDenied.value).toBe(true)
  expect(sessionStorage.length).toBe(0)
})

it('缺失 Web Crypto 时拒绝换码',async()=>{
  vi.stubGlobal('crypto', {})
  await expect(complete(params)).rejects.toThrow('Web Crypto')
  expect(oauth.authorizationCodeGrantRequest).not.toHaveBeenCalled()
})

it('HTTP 登录携带 S256 挑战，退出时撤销刷新令牌，支持返回 /home 与 /profile',async()=>{
  const assign=vi.fn()
  vi.stubGlobal('location',{protocol:'http:',assign})
  await login('/profile')
  const url=new URL(assign.mock.calls[0][0])
  expect(url.origin).toBe('http://localhost:8443')
  expect(url.searchParams.get('code_challenge_method')).toBe('S256')
  expect(oauth.calculatePKCECodeChallenge).toHaveBeenCalledWith('verifier')
  expect(await complete(new URLSearchParams('state=state&code=one'))).toBe('/profile')
  await logout(false)
  expect(oauth.revocationRequest).toHaveBeenCalledWith(expect.anything(),expect.anything(),undefined,'once',
    expect.objectContaining({[oauth.allowInsecureRequests]:true}))
  expect(oauth.processRevocationResponse).toHaveBeenCalledOnce()
})
