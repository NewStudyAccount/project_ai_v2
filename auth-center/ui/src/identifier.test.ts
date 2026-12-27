import { afterEach, expect, it, vi } from 'vitest'
import { api } from './api'

vi.mock('./session', () => ({ generation: () => 1, access: async () => 'unit-test', finish: vi.fn() }))
afterEach(() => vi.unstubAllGlobals())

it('按字符串接收嵌套与列表中的相邻 ID，拒绝数字型 ID', async () => {
  const ids = ['202612270905030042', '202612270905030043']
  const valid = { items: ids.map(id => ({ user: { id, version: 1 }, actorUserId: null })) }
  const request = vi.fn()
    .mockResolvedValueOnce(new Response(JSON.stringify(valid)))
    .mockResolvedValueOnce(new Response('{"items":[{"user":{"id":202612270905030043}}]}'))
  vi.stubGlobal('fetch', request)
  await expect(api('/admin/users')).resolves.toEqual(valid)
  await expect(api('/admin/users')).rejects.toThrow('记录标识无效')
})
