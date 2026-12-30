import type { Reason } from '../common'

export type Registered = { key: string; name: string; icon: string; query: string }
export type Node = {
  id: string
  name: string
  nodeType: 'DIRECTORY' | 'PAGE' | 'BUTTON'
  children: Node[]
  sortNo: number
  visible: boolean
  parentId?: string
  routeKey?: string
  icon?: string
  permissionCode?: string
  pageId?: string
  pageKey?: string
  treeKey?: string
  adminOnly?: boolean
  selectable?: boolean
  lockedReason?: string
  scopes?: string[]
}
// 授权树里的虚拟节点通过 treeKey 标识，没有本地菜单 ID。
export type GrantNode = Omit<Node, 'id' | 'children'> & {
  children: GrantNode[]
} & ({ id: string } | { treeKey: string; id?: never })

export type MenuList = { items: Node[]; version: string; pages?: Registered[] }
type MenuBase = { name: string; sortNo: number }
type MenuLocation = { parentId?: string | null; icon?: string; visible: boolean }
export type AddMenu = Reason & MenuBase & (
  | (MenuLocation & { nodeType: 'DIRECTORY' })
  | (MenuLocation & { nodeType: 'PAGE'; routeKey: string })
  | { nodeType: 'BUTTON'; pageId: string; permissionCode: string }
)
export type EditMenu = Reason & MenuBase & MenuLocation & { parentId: string | null }
export type MenuResult = MenuBase & {
  id: string
  version: string
  nodeType: Node['nodeType']
  pageId?: string
  permissionCode?: string
}
