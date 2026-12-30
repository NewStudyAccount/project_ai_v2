import type { CursorQuery, Reason } from '../common'
import type { RoleSummary, Scope } from './role'

export type MemberQuery = CursorQuery & { id?: string; roleId?: string; enabled?: boolean }
export type DirectoryUser = { id: string; displayName: string; enrolled: boolean }
export type Member = {
  id: string
  enabled: boolean
  version: string
  displayName?: string
  roles: RoleSummary[]
  systemRole?: 'DEFAULT' | 'ADMIN'
  pendingEnabled?: boolean
}
export type AddMember = Reason & { userId: string }
export type MemberStatus = Reason & { enabled: boolean }
export type MemberBindings = Reason & { roles: Pick<RoleSummary, 'id' | 'version'>[] }

export type EffectivePermissions = {
  computedAt: string
  visibility: string
  permissions: {
    permissionCode: string
    scopes: Scope[]
    sources: { permissionCode: string; roleId: string; roleCode: string; scope: Scope }[]
  }[]
}
