import { api, queryString } from '../client'
import type { List } from '../../types/common'
import type { Permission, PermissionQuery } from '../../types/system/permission'

const path = '/permissions'

export function listPermissions(query: PermissionQuery) {
  return api<List<Permission>>(path + '?' + queryString(query))
}
