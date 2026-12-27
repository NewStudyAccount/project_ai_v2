import { afterEach, expect, it, vi } from 'vitest'
import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import LoginPage from './LoginPage.vue'
import { passwordLengthError } from '../../api'

enableAutoUnmount(afterEach)
afterEach(() => {
  vi.unstubAllGlobals()
})

async function loginAt(path: string) {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [{ path: '/login', component: LoginPage }],
  })
  await router.push(path)
  const wrapper = mount(LoginPage, { global: { plugins: [router] } })
  await flushPromises()
  return wrapper
}

it('同源登录保留单次流程，准备失败后允许重试，且无激活或重置密码入口', async () => {
  const request = vi.fn()
    .mockResolvedValueOnce(Response.json({}))
    .mockResolvedValueOnce(Response.json({ token: 'test-only' }))
  vi.stubGlobal('fetch', request)
  const wrapper = await loginAt('/login?flowId=first')
  expect(wrapper.get('[role=alert]').text()).toContain('重试')
  await wrapper.get('button').trigger('click')
  await flushPromises()
  expect(request).toHaveBeenCalledWith('/api/v1/csrf', expect.objectContaining({ mode: 'same-origin' }))
  expect(wrapper.get('form').attributes()).toMatchObject({ action: '/login', method: 'post' })
  expect(wrapper.get<HTMLInputElement>('[name=flowId]').element.value).toBe('first')
  expect(wrapper.get<HTMLInputElement>('[name=_csrf]').element.value).toBe('test-only')
  expect(wrapper.get('button').attributes('disabled')).toBeUndefined()
  expect(wrapper.text()).not.toContain('激活账号')
  expect(wrapper.find('a[href="/activate"]').exists()).toBe(false)
})

it('重复的 flowId 不能进入提交步骤', async () => {
  const request = vi.fn()
  vi.stubGlobal('fetch', request)
  const wrapper = await loginAt('/login?flowId=a&flowId=b')
  expect(wrapper.find('form').exists()).toBe(false)
  expect(request).not.toHaveBeenCalled()
})

it('统一密码校验按 8 至 128 个 Unicode 码点并拒绝全空白', () => {
  expect(passwordLengthError('1234567')).toContain('8 至 128')
  expect(passwordLengthError('        ')).toContain('空白')
  expect(passwordLengthError('a'.repeat(129))).toContain('8 至 128')
  expect(passwordLengthError('Abcd1234')).toBe('')
  expect(passwordLengthError('🚀'.repeat(8))).toBe('')
  expect(passwordLengthError('密'.repeat(128))).toBe('')
})
