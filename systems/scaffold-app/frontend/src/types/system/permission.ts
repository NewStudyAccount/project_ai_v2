import type { CursorQuery } from '../common'
import type { RoleReference } from './role'

export type PermissionQuery = CursorQuery & {
  name?: string
  code?: string
  routeKey?: string
  adminOnly?: boolean
}
export type Permission = {
  code: string
  name: string
  origin: 'CODE' | 'MENU'
  lifecycle: 'ACTIVE' | 'DISABLED'
  sensitivity: 'NORMAL' | 'SENSITIVE'
  adminOnly: boolean
  interfaces: string[]
  scopes: string[]
  roles: RoleReference[]
  routeKey?: string
  menuId?: string
}
