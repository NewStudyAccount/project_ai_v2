import { api, ApiError, queryString } from '../client'
import type { List, Result } from '../../types/common'
import type { Audit } from '../../types/system/audit'
import type {
  Detail, DictionaryCommand, DictionaryQuery, Head, Option, References, View,
} from '../../types/system/dictionary'

const root = '/dictionaries'

export function listDictionaries(query: DictionaryQuery) {
  return api<List<Head>>(root + '?' + queryString(query))
}

export function getDictionary(id: string) {
  return api<Detail>(root + '/' + id)
}

export function getDictionaryReferences(id: string) {
  return api<References>(root + '/' + id + '/references')
}

export function listDictionaryHistory(id: string, cursor?: string) {
  return api<List<Audit>>(root + '/' + id + '/history' + (cursor === undefined ? '' : '?cursor=' + cursor))
}

export function exportDictionary(id: string) {
  return api<Option[]>(root + '/' + id + '/export')
}

export function saveDictionary(command: DictionaryCommand, reason: string) {
  const head = 'head' in command ? command.head : undefined
  const path = head ? root + '/' + head.id : root
  const data = { ...('data' in command ? command.data : {}), reason }
  switch (command.mode) {
    case 'create': return api<Result>(path, 'POST', data)
    case 'copy': return api<Result>(path + '/copy', 'POST', data, command.head.version)
    case 'import': return api<Result>(path + '/import', 'POST', data, command.head.version)
    case 'edit':
    case 'toggle': return api<Result>(path, 'PUT', data, command.head.version)
    case 'retire': return api<Result>(path, 'DELETE', data, command.head.version)
    case 'add': return api<Result>(path + '/items', 'POST', data, command.head.version)
    case 'update':
    case 'state':
    case 'setDefault':
    case 'remove':
      return api<Result>(path + '/items/' + command.itemId, command.mode === 'remove' ? 'DELETE' : 'PUT', data, command.head.version)
  }
}

export async function getDictionaryOptions(fields: string[]) {
  const list = await api<View[]>(root + '/options', 'POST', { fields })
  if (!Array.isArray(list) || list.length !== fields.length || list.some((view, index) =>
    view.field !== fields[index] || typeof view.version !== 'string' || !/^[1-9]\d*$/.test(view.version) ||
    !Array.isArray(view.items) || view.items.some(item => typeof item.value !== 'string' || typeof item.label !== 'string')
  )) {
    throw new ApiError(503, '字典响应格式错误')
  }
  return list
}
