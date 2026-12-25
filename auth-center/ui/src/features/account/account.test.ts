import { afterEach, expect, it, vi } from 'vitest'
import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import LoginPage from './LoginPage.vue'
import ActivationPage from './ActivationPage.vue'

enableAutoUnmount(afterEach)
afterEach(() => {
  vi.unstubAllGlobals()
  vi.useRealTimers()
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

it('同源登录保留单次流程，准备失败后允许重试', async () => {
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
})

it('重复的 flowId 不能进入提交步骤', async () => {
  const request = vi.fn()
  vi.stubGlobal('fetch', request)
  const wrapper = await loginAt('/login?flowId=a&flowId=b')
  expect(wrapper.find('form').exists()).toBe(false)
  expect(request).not.toHaveBeenCalled()
})

it('激活拒绝短密码，等待期间只提交一次，清除敏感输入，限流结束后可重试', async () => {
  vi.useFakeTimers({ toFake: ['setInterval', 'clearInterval', 'Date'] })
  const request = vi.fn()
    .mockResolvedValueOnce(new Response(null, { status: 429, headers: { 'Retry-After': '2' } }))
    .mockResolvedValueOnce(new Response(null, { status: 204 }))
  vi.stubGlobal('fetch', request)
  const wrapper = mount(ActivationPage, { global: { stubs: { RouterLink: true } } })
  const username = wrapper.get<HTMLInputElement>('[autocomplete=username]')
  const code = wrapper.get<HTMLInputElement>('[autocomplete=one-time-code]')
  const password = wrapper.get<HTMLInputElement>('[autocomplete=new-password]')
  const form = wrapper.get('form')
  await username.setValue('employee')
  await code.setValue('sample')
  await password.setValue('short')
  await form.trigger('submit')
  expect(password.attributes('aria-invalid')).toBe('true')
  expect(request).not.toHaveBeenCalled()
  await password.setValue('测'.repeat(15))
  await Promise.all([form.trigger('submit'), form.trigger('submit')])
  await flushPromises()
  expect(request).toHaveBeenCalledTimes(1)
  expect(request).toHaveBeenCalledWith('/api/v1/activate', expect.objectContaining({ method: 'POST' }))
  expect(username.element.value).toBe('employee')
  expect([code.element.value, password.element.value]).toEqual(['', ''])
  expect(wrapper.get('button').text()).toContain('2 秒')
  await vi.advanceTimersByTimeAsync(2000)
  await code.setValue('new-sample')
  await password.setValue('测'.repeat(15))
  await form.trigger('submit')
  await flushPromises()
  expect(wrapper.get('[role=status]').text()).toContain('重新登录')
  expect(wrapper.find('form').exists()).toBe(false)
})
