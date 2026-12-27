import { onMounted, onUnmounted, ref, shallowRef } from 'vue'
import { api, message, ApiError, type Page } from './api'
import { signedIn } from './session'

export function usePage<T>(path: () => string) {
  const rows = shallowRef<T[]>([])
  const busy = ref(false)
  const error = ref('')
  const success = ref('')
  const cursor = ref('')
  const history = ref<string[]>([])
  const next = ref('')
  let serial = 0
  let wait: number | undefined
  onUnmounted(() => { serial++; clearTimeout(wait) })
  async function load(target = cursor.value, stack = history.value) {
    const request = ++serial
    busy.value = true
    error.value = ''
    const url = path()
    try {
      const page = await api<Page<T>>(url + (target ? (url.includes('?') ? '&' : '?') + 'cursor=' + encodeURIComponent(target) : ''))
      if (serial !== request) return
      rows.value = page.items
      cursor.value = target
      history.value = stack
      next.value = page.nextCursor ?? ''
    } catch (e) {
      if (serial !== request) return
      rows.value = []
      error.value = message(e)
    } finally {
      if (serial === request) busy.value = false
    }
  }
  function page(forward: boolean) {
    if (forward) return load(next.value, [...history.value, cursor.value])
    return load(history.value.at(-1) || '', history.value.slice(0, -1))
  }
  async function change(work: () => Promise<void>, note = '操作已完成。') {
    if (busy.value) return
    busy.value = true
    success.value = error.value = ''
    try {
      await work()
      success.value = note
      if (signedIn()) await load()
      else busy.value = false
    } catch (e) {
      if (e instanceof ApiError && e.status === 409) await load()
      if (e instanceof ApiError && e.wait) {
        error.value = message(e) + `（请等待 ${e.wait} 秒后重试）`
        wait = window.setTimeout(() => { busy.value = false }, e.wait * 1000)
      } else {
        busy.value = false
        error.value = message(e)
      }
    }
  }
  onMounted(() => load())
  return { rows, busy, error, success, cursor, next, load, page, change }
}
