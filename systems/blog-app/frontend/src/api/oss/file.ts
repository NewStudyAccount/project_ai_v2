import { queryString } from '../client'
import { oss } from './common'
import type { List } from '../../types/common'
import type { Detail } from '../../types/oss/common'
import type { Asset, FileOptions, FilePage, FileQuery, Reference, Upload } from '../../types/oss/file'

const path = '/files'

export function getFileOptions() {
  return oss<FileOptions>(path + '/options')
}

export function listFiles(query: FileQuery) {
  return oss<FilePage>(path + '?' + queryString(query))
}

export function getFile(id: string) {
  return oss<Detail<Asset>>(path + '/' + id)
}

export function listFileReferences(id: string, cursor?: string) {
  return oss<List<Reference>>(path + '/' + id + '/references' + (cursor ? '?cursor=' + encodeURIComponent(cursor) : ''))
}

export function uploadFile(upload: Upload) {
  const data = new FormData()
  data.append('file', upload.file)
  data.append('storageId', upload.storageId)
  data.append('reason', upload.reason)
  return oss<Asset>(path, 'POST', data)
}

export function deleteFile(id: string, etag: string, reason: string) {
  return oss<void>(path + '/' + id, 'DELETE', { reason }, etag)
}
