import type { List } from '../common'

export type StorageOption = { id: string; name: string; isDefault: boolean }
export type Detail<T> = T & { etag: string }
export type Page<T> = List<T> & { total: number }
