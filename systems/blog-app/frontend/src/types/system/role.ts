import type { Reason } from '../common'
import type { GrantNode } from './menu'

export type RoleReference = {
  id: string
  code: string
  name: string
  roleType: 'SYSTEM' | 'MODULE' | 'CUSTOM'
  enabled: boolean
}
export type RoleSummary = RoleReference & { version: string }
export type Role = RoleSummary & { description?: string; memberCount?: number }
export type Scope = { scopeType: string; scopeTarget: string }
export type Rule = Scope & { permissionCode: string }
export type RoleDetail = Role & { rules: Rule[]; tree: GrantNode[] }
export type AddRole = Reason & {
  code: string
  name: string
  description?: string
  sourceId?: string
  sourceVersion?: string
}
export type EditRole = Reason & { name?: string; description?: string; enabled?: boolean }
export type RoleRules = Reason & { rules: (Pick<Rule, 'permissionCode'> & Partial<Scope>)[] }
