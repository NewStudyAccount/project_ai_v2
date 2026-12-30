import { queryString } from '../client'
import { oss } from './common'
import type { Reason } from '../../types/common'
import type { Detail, Page } from '../../types/oss/common'
import type {
  ChangeDefault, ConnectionResult, Storage, StorageCreate, StorageEdit, StorageQuery, StorageStatus,
} from '../../types/oss/storage'

const path = '/storages'

export function listStorages(query: StorageQuery) {
  return oss<Page<Storage>>(path + '?' + queryString(query))
}

export function getStorage(id: string) {
  return oss<Detail<Storage>>(path + '/' + id)
}

export function createStorage(data: StorageCreate) {
  return oss<Detail<Storage>>(path, 'POST', data)
}

export function updateStorage(storage: Detail<Storage>, data: StorageEdit) {
  return oss<Detail<Storage>>(path + '/' + storage.id, 'PUT', data, storage.etag)
}

export function testConnection(storage: undefined, data: StorageCreate): Promise<ConnectionResult>
export function testConnection(storage: Detail<Storage>, data: Reason | StorageEdit): Promise<ConnectionResult>
export function testConnection(storage: Detail<Storage> | undefined, data: Reason | StorageEdit) {
  const target = storage ? path + '/' + storage.id : path
  return oss<ConnectionResult>(target + '/test-connection', 'POST', data, storage?.etag)
}

export function updateStorageStatus(storage: Detail<Storage>, data: StorageStatus) {
  return oss<Detail<Storage>>(path + '/' + storage.id + '/status', 'PUT', data, storage.etag)
}

export function setDefaultStorage(storage: Detail<Storage>, data: ChangeDefault) {
  return oss<Detail<Storage>>(path + '/' + storage.id + '/default', 'PUT', data, storage.etag)
}

export function deleteStorage(storage: Detail<Storage>, reason: string) {
  return oss<void>(path + '/' + storage.id, 'DELETE', { reason }, storage.etag)
}
