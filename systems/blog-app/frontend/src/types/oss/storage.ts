import type { CursorQuery, Reason } from '../common'
import type { StorageOption } from './common'

export type StorageQuery = CursorQuery & { q?: string; enabled?: boolean }
export type Location = {
  name: string
  bucket: string
  region: string
  addressStyle: 'PATH' | 'VIRTUAL_HOST'
  endpoint: string
  publicUrl: string
}
export type Storage = Location & StorageOption & {
  enabled: boolean
  fileCount: number
  locationLocked: boolean
  version: string
}
export type Credentials = { accessKeyId: string; secretAccessKey: string }
export type StorageEdit = Reason & Location & { credentials?: Credentials }
export type StorageCreate = StorageEdit & { credentials: Credentials }
export type StorageStatus = Reason & { enabled: boolean }
export type ChangeDefault = Reason & { currentDefaultId: string }
export type ConnectionResult = { success: true }
