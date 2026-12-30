import type { CursorQuery, Reason } from '../common'
import type { Page, StorageOption } from './common'

export type FileType = 'IMAGE' | 'DOCUMENT' | 'ARCHIVE'
export type FileState = 'PERMANENT' | 'TEMPORARY' | 'REFERENCED'
export type FileQuery = CursorQuery & { q?: string; storageId?: string; fileType?: FileType; state?: FileState }
export type FileOptions = { storages: StorageOption[] }
export type Asset = {
  id: string
  version: string
  originalName: string
  storageId: string
  storageName: string
  objectKey: string
  url: string
  extension: string
  fileSize: number
  contentType: string
  fileType: FileType
  uploaderName: string
  uploaderId: string
  createdAt: string
} & (
  | { state: 'TEMPORARY'; expireAt: string; referenceCount: 0 }
  | { state: 'PERMANENT'; expireAt?: never; referenceCount: 0 }
  | { state: 'REFERENCED'; expireAt?: never; referenceCount: number }
)
export type FilePage = Page<Asset> & {
  counts: { all: number; permanent: number; referenced: number; temporary: number }
}
export type Reference = { moduleCode: string; businessType: string; businessId: string; fieldCode: string }
export type Upload = Reason & { file: File; storageId: string }
