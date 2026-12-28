import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import { defineComponent, h, ref } from 'vue'
import ConfirmAction from './ConfirmAction.vue'
import ExitPage from './ExitPage.vue'
import Workspace from './Workspace.vue'
import PersonalPage from './PersonalPage.vue'
import DevicesPage from './DevicesPage.vue'
import UsersPage from './UsersPage.vue'
import AccessPage from './AccessPage.vue'
import IntegrationsPage from './IntegrationsPage.vue'
import AuditPage from './AuditPage.vue'
import LoginPage from './features/account/LoginPage.vue'

const mocks = vi.hoisted(() => ({
  api: vi.fn(),
  finish: vi.fn(),
  clearLocal: vi.fn(),
  signOut: vi.fn(),
  signedIn: vi.fn(() => true),
  subject: vi.fn(() => '202612270609180003'),
}))

vi.mock('./api', async () => {
  const actual = await vi.importActual<typeof import('./api')>('./api')
  return { ...actual, api: mocks.api }
})
vi.mock('./session', async () => {
  const actual = await vi.importActual<typeof import('./session')>('./session')
  return {
    ...actual,
    finish: mocks.finish,
    clearLocal: mocks.clearLocal,
    signOut: mocks.signOut,
    signedIn: mocks.signedIn,
    subject: mocks.subject,
  }
})

enableAutoUnmount(afterEach)

const defaultSummary = { total: 2, active: 2, disabled: 0, activeSessions: 1, enabledSystems: 1 }

beforeEach(() => {
  mocks.api.mockReset()
  mocks.finish.mockReset()
  mocks.clearLocal.mockReset()
  mocks.signOut.mockReset()
  mocks.signedIn.mockReturnValue(true)
  mocks.subject.mockReturnValue('202612270609180003')
  HTMLDialogElement.prototype.showModal = function () { this.setAttribute('open', '') }
  HTMLDialogElement.prototype.close = function () { this.removeAttribute('open') }
})

afterEach(() => {
  document.querySelector('meta[name="login-error"]')?.remove()
  vi.unstubAllGlobals()
})

it('确认框初始聚焦取消、循环焦点、Esc 关闭并恢复焦点到触发按钮', async () => {
  const Host = defineComponent({
    setup() {
      const confirm = ref<InstanceType<typeof ConfirmAction>>()
      const result = ref<boolean | null>(null)
      async function open() {
        result.value = (await confirm.value?.ask('测试影响范围', '停用')) ?? null
      }
      return () => h('div', [
        h('button', { id: 'trigger', onClick: open }, '触发'),
        h('span', { id: 'res' }, String(result.value)),
        h(ConfirmAction, { ref: confirm }),
      ])
    },
  })
  const wrapper = mount(Host, { attachTo: document.body })
  const trigger = wrapper.get<HTMLButtonElement>('#trigger')
  trigger.element.focus()
  await trigger.trigger('click')
  await flushPromises()
  const buttons = wrapper.findAll('dialog button')
  expect(document.activeElement).toBe(buttons[0]!.element)
  await wrapper.get('dialog').trigger('keydown', { key: 'Tab', shiftKey: true })
  expect(document.activeElement).toBe(buttons[1]!.element)
  await wrapper.get('dialog').trigger('keydown', { key: 'Tab' })
  expect(document.activeElement).toBe(buttons[0]!.element)
  await wrapper.get('dialog').trigger('cancel')
  await flushPromises()
  expect(wrapper.get('#res').text()).toBe('false')
  expect(document.activeElement).toBe(trigger.element)
})

it('登录失败保留账号并清空密码；退出失败清除本地令牌且不自动授权', async () => {
  const meta = document.createElement('meta')
  meta.name = 'login-error'
  meta.content = '登录失败，请检查账号和密码。'
  meta.dataset.username = 'alice'
  meta.dataset.flow = 'flow-123'
  document.head.appendChild(meta)
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(Response.json({ token: 'csrf-1' })))
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [{ path: '/login', component: LoginPage }, { path: '/sign-out', component: ExitPage }, { path: '/home', component: { template: '<div/>' } }],
  })
  await router.push('/login')
  const login = mount(LoginPage, { global: { plugins: [router] } })
  await flushPromises()
  expect(login.get<HTMLInputElement>('[name=username]').element.value).toBe('alice')
  expect(login.get<HTMLInputElement>('[name=password]').element.value).toBe('')
  expect(login.get('[role=alert]').text()).toContain('登录失败')
  expect(login.text()).not.toContain('激活账号')

  mocks.signOut.mockRejectedValueOnce(new Error('network'))
  await router.push('/sign-out')
  const exit = mount(ExitPage, { global: { plugins: [router] } })
  await exit.get('button.danger').trigger('click')
  await flushPromises()
  expect(mocks.clearLocal).toHaveBeenCalledOnce()
  expect(exit.get('[role=alert]').text()).toContain('退出未确认')
  expect(mocks.finish).not.toHaveBeenCalled()
})

it('工作台空态、加载失败重试及普通员工禁止进入管理路由', async () => {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/home', component: Workspace },
      { path: '/me', component: Workspace },
      { path: '/me/sessions', component: Workspace },
      { path: '/sign-out', component: Workspace },
      { path: '/admin/users', component: Workspace },
    ],
  })
  mocks.api.mockRejectedValueOnce(new Error('服务暂不可用。 追踪号 t-1'))
  await router.push('/home')
  const wrapper = mount(Workspace, { global: { plugins: [router] } })
  await flushPromises()
  expect(wrapper.get('[role=alert]').text()).toContain('追踪号 t-1')

  const emp = { id: '202612270609180003', username: 'emp', displayName: '普通员工', status: 'ACTIVE', isAdmin: false, version: 1, avatarUrl: null, phone: null, email: null }
  mocks.api.mockResolvedValueOnce({ user: emp, systems: [] })
  await wrapper.get('button').trigger('click')
  await flushPromises()
  expect(wrapper.text()).toContain('暂无可进入的系统，请联系管理员开通')
  expect(wrapper.get('header nav').text()).not.toContain('管理')

  mocks.api.mockResolvedValueOnce({ user: emp, systems: [] })
  await router.push('/admin/users')
  await flushPromises()
  expect(wrapper.text()).toContain('无管理权限')
})

it('个人资料版本冲突可重读复位，修改密码按 8 至 128 字符校验并退出全部设备', async () => {
  const { ApiError } = await import('./api')
  const user = { id: '202612270609180003', username: 'emp', displayName: '员工甲', status: 'ACTIVE' as const, isAdmin: false, version: 1, avatarUrl: null, phone: null, email: null }
  mocks.api.mockRejectedValueOnce(new ApiError('状态已变化，请刷新后重试。', 409))
  const wrapper = mount(PersonalPage, { props: { user }, global: { stubs: { RouterLink: true } } })
  await wrapper.findAll('form')[0]!.trigger('submit')
  await flushPromises()
  expect(wrapper.get('[role=alert]').text()).toContain('状态已变化')
  expect(wrapper.text()).toContain('读取最新资料')

  await wrapper.setProps({ user: { ...user, displayName: '员工甲新', version: 2 } })
  await flushPromises()
  expect(wrapper.get<HTMLInputElement>('input').element.value).toBe('员工甲新')

  const pwInputs = wrapper.findAll<HTMLInputElement>('input[type=password]')
  await pwInputs[0]!.setValue('OldPass@2026')
  await pwInputs[1]!.setValue('1234567')
  await wrapper.findAll('form')[1]!.trigger('submit')
  expect(wrapper.get('#me-password-hint').text()).toContain('8 至 128')

  mocks.api.mockResolvedValueOnce(undefined)
  await pwInputs[1]!.setValue('NewPass@2026')
  await pwInputs[2]!.setValue('NewPass@2026')
  const submit = wrapper.findAll('form')[1]!.trigger('submit')
  await flushPromises()
  await wrapper.get('dialog button.danger').trigger('click')
  await submit
  await flushPromises()
  expect(mocks.api).toHaveBeenCalledWith('/me/password', 'PUT', expect.objectContaining({ newPassword: 'NewPass@2026' }))
  expect(mocks.finish).toHaveBeenCalledWith('密码已更新，所有设备已退出。', true)
})

it('设备管理区分当前会话与远端会话撤销', async () => {
  const router = createRouter({ history: createMemoryHistory(), routes: [{ path: '/me/sessions', component: DevicesPage }] })
  await router.push('/me/sessions')
  mocks.api.mockResolvedValueOnce({
    items: [
      { sessionId: '202612270905030052', deviceLabel: 'Chrome', createdAt: '2026-01-01T00:00:00Z', lastSeenAt: '2026-01-01T01:00:00Z', expiresAt: '2026-01-01T08:00:00Z', current: true },
      { sessionId: '202612270905030053', deviceLabel: 'Edge', createdAt: '2026-01-01T00:00:00Z', lastSeenAt: '2026-01-01T01:00:00Z', expiresAt: '2026-01-01T08:00:00Z', current: false },
    ],
  })
  const wrapper = mount(DevicesPage, { global: { plugins: [router] } })
  await flushPromises()
  mocks.api.mockResolvedValueOnce(undefined).mockResolvedValueOnce({
    items: [{ sessionId: '202612270905030052', deviceLabel: 'Chrome', createdAt: '2026-01-01T00:00:00Z', lastSeenAt: '2026-01-01T01:00:00Z', expiresAt: '2026-01-01T08:00:00Z', current: true }],
  })
  await wrapper.findAll('tbody button')[1]!.trigger('click')
  await flushPromises()
  await wrapper.get('dialog button.danger').trigger('click')
  await flushPromises()
  expect(mocks.finish).not.toHaveBeenCalled()

  mocks.api.mockResolvedValueOnce(undefined)
  mocks.signedIn.mockReturnValue(false)
  await wrapper.findAll('tbody button')[0]!.trigger('click')
  await flushPromises()
  await wrapper.get('dialog button.danger').trigger('click')
  await flushPromises()
  expect(mocks.finish).toHaveBeenCalledWith('当前设备已退出。', true)
})

it('新版员工账号管理：两态模型、抽屉新建与生成初始密码、管理员直接改密、停用保留凭据与相邻 18 位 ID', async () => {
  const adminId = '202612270606470000'
  const firstUser = '202612270905030042'
  const secondUser = '202612270905030043'
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [{ path: '/admin/users', component: UsersPage }],
  })
  const initialUsers = [
    { id: adminId, username: 'admin', displayName: '系统管理员', status: 'ACTIVE', isAdmin: true, version: 1, avatarUrl: null, phone: null, email: null, grantedSystemCount: 1, activeSessionCount: 1 },
    { id: firstUser, username: 'emp42', displayName: '员工42', status: 'ACTIVE', isAdmin: false, version: 1, avatarUrl: null, phone: null, email: null, grantedSystemCount: 1, activeSessionCount: 2 },
    { id: secondUser, username: 'emp43', displayName: '员工43', status: 'DISABLED', isAdmin: false, version: 2, avatarUrl: null, phone: null, email: null, grantedSystemCount: 0, activeSessionCount: 0 },
  ]
  mocks.api.mockResolvedValueOnce({
    items: initialUsers,
    summary: { total: 3, active: 2, disabled: 1, activeSessions: 3, enabledSystems: 1 },
  })
  await router.push('/admin/users')
  const wrapper = mount(UsersPage, { global: { plugins: [router] } })
  await flushPromises()

  const rows = wrapper.findAll('tbody tr')
  expect(rows[0]!.text()).toContain('中心管理员 · 受保护')
  expect(rows[1]!.text()).toContain('正常')
  expect(rows[2]!.text()).toContain('已停用')
  expect(wrapper.text()).not.toContain('待激活')
  expect(wrapper.text()).not.toContain('发激活码')

  // 1. 抽屉新建账号（一键生成模式）展示一次性初始密码
  mocks.api.mockResolvedValueOnce({ items: [{ id: '202612270609170008', systemKey: 'team', name: '团队', entryUrl: 'http://team.test', status: 'ENABLED', version: 1 }] })
  await wrapper.get('button.primary').trigger('click')
  await flushPromises()
  const createInputs = wrapper.findAll<HTMLInputElement>('#create-user-form input')
  await createInputs[0]!.setValue('newemp')
  await createInputs[1]!.setValue('新员工')
  mocks.api
    .mockResolvedValueOnce({
      user: { id: '202612270905030044', username: 'newemp', displayName: '新员工', status: 'ACTIVE', isAdmin: false, version: 1, avatarUrl: null, phone: null, email: null },
      initialPassword: 'GenInit#2026ab',
    })
    .mockResolvedValueOnce({ items: initialUsers, summary: defaultSummary })
  await wrapper.get('#create-user-form').trigger('submit')
  await flushPromises()
  expect(mocks.api).toHaveBeenCalledWith('/admin/users', 'POST', {
    username: 'newemp', displayName: '新员工', passwordMode: 'GENERATED',
  })
  expect(wrapper.get('.secret code').text()).toBe('GenInit#2026ab')
  await wrapper.get('.secret button').trigger('click')
  expect(wrapper.find('.secret').exists()).toBe(false)

  // 2. 对普通员工 emp42 执行管理员直接改密（无重置码）
  const emp42Ops = wrapper.findAll('tbody tr')[1]!.findAll('button')
  const pwdBtn = emp42Ops.find(b => b.text() === '修改密码')!
  await pwdBtn.trigger('click')
  await flushPromises()
  mocks.api
    .mockResolvedValueOnce({ version: 2, generatedPassword: 'AdminSet#2026xy' })
    .mockResolvedValueOnce({ items: initialUsers, summary: defaultSummary })
  await wrapper.get('#admin-pwd-form').trigger('submit')
  await flushPromises()
  expect(mocks.api).toHaveBeenCalledWith(`/admin/users/${firstUser}/password`, 'PUT', {
    version: 1, passwordMode: 'GENERATED',
  })
  expect(wrapper.get('.secret code').text()).toBe('AdminSet#2026xy')

  // 3. 停用确认明确提示保留原密码凭据；恢复提交 status=ACTIVE
  const toggleBtn = wrapper.findAll('tbody tr')[1]!.findAll('button').find(b => b.text() === '停用')!
  await toggleBtn.trigger('click')
  await flushPromises()
  expect(wrapper.get('dialog[aria-labelledby="confirm-title"]').text()).toContain('保留当前密码凭据')
  await wrapper.get('dialog[aria-labelledby="confirm-title"] button:not(.danger)').trigger('click')
  await flushPromises()

  const restoreBtn = wrapper.findAll('tbody tr')[2]!.findAll('button').find(b => b.text() === '恢复')!
  mocks.api.mockResolvedValueOnce(undefined).mockResolvedValueOnce({ items: initialUsers, summary: defaultSummary })
  await restoreBtn.trigger('click')
  await flushPromises()
  await wrapper.get('dialog[aria-labelledby="confirm-title"] button.primary').trigger('click')
  await flushPromises()
  expect(mocks.api).toHaveBeenCalledWith(`/admin/users/${secondUser}/status`, 'PUT', {
    version: 2, status: 'ACTIVE',
  })
})

it('系统、客户端抽屉配置、相邻 18 位系统 ID 与审计详情抽屉', async () => {
  const first = '202612270905030042'
  const second = '202612270905030043'
  const sites = [first, second].map((id, i) => ({ id, systemKey: 'team' + i, name: '团队' + i, entryUrl: 'http://team.test', status: 'ENABLED', version: 1 }))

  // 系统标识拒绝保留字 auth-center
  mocks.api.mockResolvedValueOnce({ items: [] })
  const systems = mount(IntegrationsPage, { props: { clients: false } })
  await flushPromises()
  await systems.get('button.primary').trigger('click')
  const inputs = systems.findAll<HTMLInputElement>('#integration-form input')
  await inputs[0]!.setValue('auth-center')
  await inputs[1]!.setValue('非法系统')
  await inputs[2]!.setValue('http://bad.test/')
  await systems.get('#integration-form').trigger('submit')
  expect(systems.get('#integration-form [role=alert]').text()).toContain('auth-center')

  // 客户端在抽屉中选择相邻系统 ID 保存并重查
  mocks.api.mockResolvedValueOnce({ items: [] })
  const clients = mount(IntegrationsPage, { props: { clients: true } })
  await flushPromises()
  mocks.api.mockResolvedValueOnce({ items: sites })
  await clients.get('button.primary').trigger('click')
  await flushPromises()
  await clients.get('#integration-form input').setValue('team-web')
  const selector = clients.get('#integration-form select')
  await selector.setValue(first)
  await selector.setValue(second)
  await clients.get('#integration-form textarea').setValue('https://team.test/callback')
  await clients.get('#integration-form').trigger('submit')
  expect(clients.get('#integration-form [role=alert]').text()).toContain('HTTP 回调')
  await clients.get('#integration-form textarea').setValue('http://team.test/callback')
  mocks.api.mockResolvedValueOnce({}).mockResolvedValueOnce({
    items: [{
      id: '202612270905030044', clientId: 'team-web', purpose: 'SYSTEM_SPA',
      systemId: second, redirectUris: ['http://team.test/callback'], scopes: ['openid', 'profile', 'team1.api'],
      directoryEnabled: false, status: 'DISABLED', version: 1,
    }],
  })
  await clients.get('#integration-form').trigger('submit')
  await flushPromises()
  expect(mocks.api).toHaveBeenCalledWith('/admin/clients', 'POST',
    expect.objectContaining({ systemId: second, scopes: ['openid', 'profile', 'team1.api'] }))
  expect(clients.text()).toContain('team-web')

  // 审计页校验时间跨度并在抽屉展示脱敏 safeDetails
  mocks.api.mockResolvedValueOnce({
    items: [{
      eventId: '202612270905030062', occurredAt: '2026-12-27T01:06:00Z', actorType: 'USER',
      actorUserId: first, actorRef: null, action: 'ADMIN_PASSWORD_SET', targetType: 'USER',
      targetId: second, result: 'SUCCESS', traceId: 'trace-62', safeDetails: { passwordMode: 'GENERATED' },
    }],
  })
  const audit = mount(AuditPage)
  await flushPromises()
  await audit.get('tbody button').trigger('click')
  await flushPromises()
  expect(audit.get('dialog.drawer').text()).toContain('passwordMode')
  expect(audit.get('dialog.drawer').text()).toContain('GENERATED')

  const dt = audit.findAll<HTMLInputElement>('input[type=datetime-local]')
  await dt[0]!.setValue('2026-01-01T00:00')
  await dt[1]!.setValue('2026-03-01T00:00')
  await audit.get('form').trigger('submit')
  expect(audit.get('[role=alert]').text()).toContain('31 天')
})

it('准入页独立路由保持兼容且 409 冲突自动重读', async () => {
  const { ApiError } = await import('./api')
  const userId = '202612270905030043'
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [{ path: '/admin/users/:id/access', component: AccessPage }, { path: '/admin/users', component: { template: '<div/>' } }],
  })
  await router.push(`/admin/users/${userId}/access`)
  const user = { id: userId, username: 'emp43', displayName: '员工43', status: 'ACTIVE', isAdmin: false, version: 2, avatarUrl: null, phone: null, email: null }
  mocks.api
    .mockResolvedValueOnce(user)
    .mockResolvedValueOnce([{ system: { systemKey: 'team', name: '团队', entryUrl: 'http://team.test', status: 'ENABLED' }, granted: false, role: null, implicit: false, version: 0 }])
  const access = mount(AccessPage, { global: { plugins: [router] } })
  await flushPromises()
  expect(access.text()).toContain('未授权')
  await access.get('input[type=checkbox]').setValue(true)
  mocks.api
    .mockRejectedValueOnce(new ApiError('版本冲突', 409))
    .mockResolvedValueOnce(user)
    .mockResolvedValueOnce([{ system: { systemKey: 'team', name: '团队', entryUrl: 'http://team.test', status: 'ENABLED' }, granted: true, role: 'DEFAULT', implicit: false, version: 1 }])
  await access.get('.grant-row button').trigger('click')
  await flushPromises()
  expect(access.get('[role=alert]').text()).toContain('版本冲突')
  expect(access.text()).toContain('显式授权')
  expect(mocks.api).toHaveBeenCalledWith('/admin/users/' + userId + '/access/team', 'PUT', { version: 0, role: 'DEFAULT' })
})

it('建号取消提权确认保留手动密码，系统授权抽屉展示来源/锁定与保护提示，首次启用选首位管理员与审计角色摘要', async () => {
  const adminId = '202612270606470000'
  const empId = '202612270905030042'
  const disabledId = '202612270905030043'
  const siteId = '202612270905030010'
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/home', component: Workspace },
      { path: '/me', component: Workspace },
      { path: '/me/sessions', component: Workspace },
      { path: '/sign-out', component: Workspace },
      { path: '/admin/users', component: UsersPage },
    ],
  })

  // 1. 工作台区分系统管理员、默认准入初始角色、显式初始角色
  mocks.subject.mockReturnValue(adminId)
  mocks.api.mockResolvedValueOnce({
    user: { id: adminId, username: 'admin', displayName: '中心管理员', status: 'ACTIVE', isAdmin: true, version: 1, avatarUrl: null, phone: null, email: null },
    systems: [
      { systemKey: 'sys-a', name: '系统A', entryUrl: 'http://a.test/', status: 'ENABLED', role: 'ADMIN', implicit: false },
      { systemKey: 'sys-b', name: '系统B', entryUrl: 'http://b.test/', status: 'ENABLED', role: 'DEFAULT', implicit: true },
      { systemKey: 'sys-c', name: '系统C', entryUrl: 'http://c.test/', status: 'ENABLED', role: 'DEFAULT', implicit: false },
    ],
  })
  await router.push('/home')
  const home = mount(Workspace, { global: { plugins: [router] } })
  await flushPromises()
  expect(home.text()).toContain('系统管理员')
  expect(home.text()).toContain('初始角色 · 默认准入')
  expect(home.text()).toContain('初始角色')
  home.unmount()

  // 2. UsersPage：建号取消提权确认不发请求且不清空手动密码；中心管理员抽屉复选框锁定但可切换角色；停用账号显示保护提示
  const usersList = [
    { id: adminId, username: 'admin', displayName: '中心管理', status: 'ACTIVE', isAdmin: true, version: 1, avatarUrl: null, phone: null, email: null, grantedSystemCount: 1, activeSessionCount: 1 },
    { id: empId, username: 'emp', displayName: '员工', status: 'ACTIVE', isAdmin: false, version: 1, avatarUrl: null, phone: null, email: null, grantedSystemCount: 1, activeSessionCount: 1 },
    { id: disabledId, username: 'off', displayName: '停用员工', status: 'DISABLED', isAdmin: false, version: 2, avatarUrl: null, phone: null, email: null, grantedSystemCount: 0, activeSessionCount: 0 },
  ]
  mocks.api.mockResolvedValueOnce({ items: usersList, summary: defaultSummary })
  await router.push('/admin/users')
  const page = mount(UsersPage, { global: { plugins: [router] } })
  await flushPromises()

  mocks.api.mockResolvedValueOnce({
    items: [{ id: siteId, systemKey: 'team', name: '团队', entryUrl: 'http://team.test/', status: 'ENABLED', version: 1, initialized: true }],
  })
  await page.get('button.primary').trigger('click')
  await flushPromises()
  const formInputs = page.findAll<HTMLInputElement>('#create-user-form input')
  await formInputs[0]!.setValue('u1')
  await formInputs[1]!.setValue('员工一')
  await page.findAll('#create-user-form .mode-switch button')[1]!.trigger('click')
  await flushPromises()
  const pwds = page.findAll<HTMLInputElement>('#create-user-form input[type=password]')
  await pwds[0]!.setValue('Manual#2026aa')
  await pwds[1]!.setValue('Manual#2026aa')
  await page.get('#create-user-form input[type=checkbox]').setValue(true)
  await flushPromises()
  await page.get('#create-user-form select').setValue('ADMIN')
  const createPromise = page.get('#create-user-form').trigger('submit')
  await flushPromises()
  await page.get('dialog[aria-labelledby="confirm-title"] button:not(.danger)').trigger('click')
  await createPromise
  await flushPromises()
  expect(mocks.api).not.toHaveBeenCalledWith('/admin/users', 'POST', expect.anything())
  expect(pwds[0]!.element.value).toBe('Manual#2026aa')

  // 打开中心管理员系统授权抽屉：复选框锁定但可选角色
  mocks.api.mockResolvedValueOnce([
    { system: { systemKey: 'team', name: '团队', entryUrl: 'http://team.test/', status: 'ENABLED' }, granted: true, role: 'DEFAULT', implicit: true, version: 0 },
  ])
  await page.findAll('tbody tr')[0]!.findAll('button').find(b => b.text().includes('系统授权'))!.trigger('click')
  await flushPromises()
  expect(page.get('dialog.drawer[open]').text()).toContain('默认准入')
  expect(page.get<HTMLInputElement>('.grant-row input[type=checkbox]').element.disabled).toBe(true)
  expect(page.get<HTMLSelectElement>('.grant-row select').element.disabled).toBe(false)

  // 打开停用账号系统授权抽屉：显示保护提示
  mocks.api.mockResolvedValueOnce([
    { system: { systemKey: 'team', name: '团队', entryUrl: 'http://team.test/', status: 'ENABLED' }, granted: false, role: null, implicit: false, version: 1 },
  ])
  await page.findAll('tbody tr')[2]!.findAll('button').find(b => b.text().includes('系统授权'))!.trigger('click')
  await flushPromises()
  expect(page.get('dialog.drawer[open]').text()).toContain('该账号当前已停用，禁止授予系统授权')

  // 3. 首次启用系统选择首位管理员，失败保留抽屉，成功提交 firstAdminId
  mocks.api.mockResolvedValueOnce({
    items: [{ id: siteId, systemKey: 'team', name: '团队', entryUrl: 'http://team.test/', status: 'DISABLED', version: 1, initialized: false }],
  })
  const sysPage = mount(IntegrationsPage, { props: { clients: false } })
  await flushPromises()
  mocks.api.mockResolvedValueOnce({ items: [usersList[1]] })
  await sysPage.findAll('tbody button').find(b => b.text() === '启用')!.trigger('click')
  await flushPromises()
  await sysPage.get('dialog.drawer select').setValue(empId)
  mocks.api.mockResolvedValueOnce(undefined).mockResolvedValueOnce({
    items: [{ id: siteId, systemKey: 'team', name: '团队', entryUrl: 'http://team.test/', status: 'ENABLED', version: 2, initialized: true }],
  })
  const actPromise = sysPage.findAll('dialog.drawer button').find(b => b.text() === '启用并授权')!.trigger('click')
  await flushPromises()
  await sysPage.get('dialog[aria-labelledby="confirm-title"] button.danger').trigger('click')
  await actPromise
  await flushPromises()
  expect(mocks.api).toHaveBeenCalledWith(`/admin/systems/${siteId}/status`, 'PUT',
    { status: 'ENABLED', version: 1, firstAdminId: empId })

  // 4. AuditPage 展示角色变更与成员状态协作详情
  mocks.api.mockResolvedValueOnce({
    items: [{
      eventId: '202612270905030063', occurredAt: '2026-12-27T01:06:00Z', actorType: 'USER',
      actorUserId: adminId, actorRef: null, action: 'ACCESS_CHANGE', targetType: 'ACCESS',
      targetId: empId, result: 'SUCCESS', traceId: 'trace-63',
      safeDetails: { systemKey: 'team', beforeRole: 'DEFAULT', afterRole: 'ADMIN', memberVersion: '3', enabled: false },
    }],
  })
  const audit = mount(AuditPage)
  await flushPromises()
  await audit.get('tbody button').trigger('click')
  await flushPromises()
  expect(audit.get('dialog.drawer').text()).toContain('team · DEFAULT → ADMIN')
  expect(audit.get('dialog.drawer').text()).toContain('team · 停用 · 版本 3')
})
