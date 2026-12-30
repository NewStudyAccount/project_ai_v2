import type { CursorQuery } from '../common'

export type AuditQuery = CursorQuery & {
  moduleCode?: string
  targetId?: string
  actorId?: string
  outcome?: string
  from?: string
  to?: string
  requestId?: string
}
export type Audit = {
  id: string
  moduleCode: string
  actionCode: string
  actorId?: string | null
  actorName?: string
  actorSource: 'MEMBER' | 'OPERATOR' | 'SYSTEM'
  targetType?: string
  targetId: string
  outcome: 'SUCCESS' | 'DENIED' | 'FAILED'
  requestId: string
  createdAt: string
  reason?: string | null
  detail?: Record<string, unknown>
}
