import { defineStore, storeToRefs } from 'pinia'
import { computed, onMounted, onScopeDispose, onUnmounted, ref, shallowReactive, watch } from 'vue'
import { getDictionaryOptions } from '../../api/system/dictionary'
import type { View } from '../../types/system/dictionary'
import { pinia } from '../pinia'
import { context } from '../workspace'

export const fields = {
  member: 'sys.member.enabled',
  role: 'sys.role.roleType',
  permission: 'sys.permission.sensitivity',
  menu: 'sys.menu.nodeType',
  audit: 'sys.audit.outcome',
} as const

export const attributes = {
  member: 'enabled',
  role: 'roleType',
  permission: 'sensitivity',
  menu: 'nodeType',
  audit: 'outcome',
} as const

const useDictionaryStore = defineStore('system.dictionary', () => {
  const views = shallowReactive(new Map<string, View>())
  const revision = ref(0)
  const pending = new Map<string, Promise<void>>()
  const requests = new Map<string, number>()
  let serial = 0
  const channel = typeof BroadcastChannel === 'function' ? new BroadcastChannel('scaffold-app.dictionary') : null

  function invalidate(notify = false) {
    pending.clear()
    requests.clear()
    views.clear()
    revision.value++
    if (notify) channel?.postMessage('invalidate')
  }

  if (channel) {
    channel.onmessage = event => { if (event.data === 'invalidate') invalidate() }
    onScopeDispose(() => channel.close())
  }
  watch(
    () => JSON.stringify([context.value?.memberId, context.value?.permissions, context.value?.roles, context.value?.policyVersion]),
    () => invalidate(),
    { flush: 'sync' },
  )

  function loadFields(keys: string[]): Promise<void> {
    const current = revision.value
    const batch = [...new Set(keys)].sort()
    const key = batch.join(',')
    const existing = pending.get(key)
    if (existing) return existing

    // 批次可能只重叠部分字段，每个字段只接受最近一次请求的结果。
    const ticket = ++serial
    batch.forEach(field => requests.set(field, ticket))
    const task = getDictionaryOptions(batch).then(list => {
      if (current !== revision.value) return
      for (const view of list) {
        if (requests.get(view.field) !== ticket) continue
        const prior = views.get(view.field)
        if (!prior || prior.code !== view.code || BigInt(view.version) > BigInt(prior.version)) {
          views.set(view.field, view)
        }
      }
    }).catch(error => {
      if (current !== revision.value) return
      for (const field of batch) {
        if (requests.get(field) === ticket) views.delete(field)
      }
      throw error
    }).finally(() => {
      if (pending.get(key) === task) pending.delete(key)
    })
    pending.set(key, task)
    return task
  }

  return { views, revision, invalidate, loadFields }
})

const dictionary = useDictionaryStore(pinia)
export const { revision } = storeToRefs(dictionary)
export const { invalidate, loadFields } = dictionary

export function lookup(field: string, value: unknown) {
  return dictionary.views.get(field)?.items.find(option => option.value === String(value))
}

export function useDictionary(field: string) {
  const error = ref(''), loading = ref(false)
  let seq = 0
  async function refresh() {
    const id = ++seq
    error.value = ''
    if (!context.value) {
      loading.value = false
      return
    }
    loading.value = true
    try {
      await loadFields([field])
    } catch (e) {
      if (id === seq) error.value = e instanceof Error ? e.message : '字典加载失败'
    } finally {
      if (id === seq) loading.value = false
    }
  }

  watch(revision, refresh)
  onMounted(() => {
    void refresh()
    window.addEventListener('focus', refresh)
  })
  onUnmounted(() => {
    seq++
    window.removeEventListener('focus', refresh)
  })
  return { view: computed(() => dictionary.views.get(field)), error, loading, refresh }
}
