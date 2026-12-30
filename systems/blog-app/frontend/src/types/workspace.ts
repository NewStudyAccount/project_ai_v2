import type { Node } from './system/menu'

export type Context = {
  memberId: string
  permissions: string[]
  menus: Node[]
  roles: string[]
  policyVersion: string
  directory: boolean
}
