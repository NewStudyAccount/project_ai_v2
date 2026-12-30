import { api, queryString } from '../client'
import type { CursorQuery, List, Reason, Result } from '../../types/common'
import type { AddRole, EditRole, Role, RoleDetail, RoleRules } from '../../types/system/role'

const path = '/roles'

export function listRoles(query: CursorQuery) {
  return api<List<Role>>(path + '?' + queryString(query))
}

export async function listAllRoles() {
  const result: Role[] = []
  let cursor: string | undefined
  do {
    const page = await listRoles({ limit: 100, cursor })
    result.push(...page.items)
    cursor = page.nextCursor
  } while (cursor)
  return result
}

export function getRole(id: string) {
  return api<RoleDetail>(path + '/' + id)
}

export function createRole(data: AddRole) {
  return api<Result>(path, 'POST', data)
}

export function updateRole(id: string, version: string, data: EditRole) {
  return api<Result>(path + '/' + id, 'PATCH', data, version)
}

export function deleteRole(id: string, version: string, data: Reason) {
  return api<Result>(path + '/' + id, 'DELETE', data, version)
}

export function updateRoleRules(id: string, version: string, data: RoleRules) {
  return api<Result>(path + '/' + id + '/rules', 'PUT', data, version)
}
