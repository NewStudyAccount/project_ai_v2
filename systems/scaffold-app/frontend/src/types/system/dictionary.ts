import type { CursorQuery } from '../common'

export type Color = 'red' | 'amber' | 'green' | 'blue' | 'violet' | 'gray'
export type Structure = 'FLAT' | 'TREE'
export type DictionaryQuery = CursorQuery & { q?: string; origin?: 'SYSTEM' | 'BUSINESS' }
export type Head = {
  id: string
  code: string
  name: string
  version: string
  description: string | null
  origin: 'SYSTEM' | 'BUSINESS'
  structure: Structure
  enabled: boolean
  defaultItemId: string | null
}

export type Option = {
  value: string
  label: string
  color: Color
  parent: string | null
  sort: number
  enabled: boolean
  remark: string | null
}
// 导入时只要求值和标签，读取时服务端已填充其余字段。
export type OptionInput = Pick<Option, 'value' | 'label'> & Partial<Option>
export type Entry = { id: string; option: Option }
export type Detail = { head: Head; items: Entry[] }
export type View = Pick<Head, 'code' | 'version' | 'structure'> & {
  field: string
  defaultValue: string | null
  items: Option[]
}
export type References = {
  bindings: number
  positions: string[]
  available: boolean
  total: number | null
  counts: { value: string; count: number }[]
}

type NameFields = { name: string; description?: string | null }
type ItemFields = { option: OptionInput; makeDefault: boolean }
export type DictionaryCommand =
  | { mode: 'create'; data: NameFields & { code: string; structure: Structure } }
  | { mode: 'copy'; head: Head; data: NameFields & { code: string } }
  | { mode: 'edit' | 'toggle'; head: Head; data: NameFields & { enabled: boolean } }
  | { mode: 'retire'; head: Head }
  | { mode: 'import'; head: Head; data: { items: OptionInput[] } }
  | { mode: 'add'; head: Head; data: ItemFields }
  | { mode: 'update' | 'state' | 'setDefault'; head: Head; itemId: string; data: ItemFields }
  | { mode: 'remove'; head: Head; itemId: string }
