import { api, queryString } from '../client'
import type { List } from '../../types/common'
import type { Audit, AuditQuery } from '../../types/system/audit'

const path = '/audit'

export function listAuditLogs(query: AuditQuery) {
  return api<List<Audit>>(path + '?' + queryString(query))
}

export function getAuditLog(id: string) {
  return api<Audit>(path + '/' + id)
}
