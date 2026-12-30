import type { RoleReference } from './system/role'

export type CursorQuery = { limit?: number; cursor?: string }
export type List<T> = { items: T[]; nextCursor?: string }
export type Result = { id: string; version?: string }
export type Reason = { reason: string }
export type ErrorResponse = {
  code: string
  message: string
  traceId: string
  conflicts?: RoleReference[]
}

// 通用表格和详情弹窗按字段名读取不同的业务记录。
export type Row = Record<string, unknown>
