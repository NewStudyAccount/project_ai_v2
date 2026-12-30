import { computed, ref, shallowRef, type Directive } from 'vue'
import { defineStore, storeToRefs } from 'pinia'
import { pinia } from './pinia'
import type { Key } from '../router/pages'

export interface Node {
  id: string; name:string; nodeType:'DIRECTORY'|'PAGE'|'BUTTON'; children:Node[]
  sortNo:number; routeKey?:string; icon?:string; visible:boolean; permissionCode?:string
  parentId?:string; pageId?:string; pageKey?:string; treeKey?:string; adminOnly?:boolean; selectable?:boolean; lockedReason?:string; scopes?:string[]
}
export interface Context { memberId:string; permissions:string[]; menus:Node[]; roles:string[]; policyVersion:string; directory:boolean }
const useWorkspaceStore = defineStore('workspace', () => ({
  context: shallowRef<Context>(),
  notice: ref(''),
  tabs: ref<Key[]>([]),
}))
export const { context, notice, tabs } = storeToRefs(useWorkspaceStore(pinia))
export const hasPermission = (code:string) => !!context.value?.permissions.includes(code)
export const hasRole = (code:string) => !!context.value?.roles.includes(code)
export const hasAnyPermission = (codes:string[]) => codes.some(hasPermission)
export const hasAllPermissions = (codes:string[]) => codes.every(hasPermission)
export const canWrite = (code:string) => hasRole('ADMIN') && hasPermission('sys.'+code)
export const permission: Directive<HTMLElement,string> = (el,binding) => { el.hidden = !hasPermission(binding.value) }
export const allowed = (key:string) => key==='ossStorage' ? hasRole('ADMIN') && hasPermission('oss.storage.read')
  : key==='ossFile' ? hasPermission('oss.file.read') : hasPermission('sys.'+key+'.read')
export function routeAccess(name:unknown) {
  if (context.value && name && !allowed(String(name))) return '/denied'
  return true
}
export function flatten(nodes:Node[]):Node[] { return nodes.flatMap(n => [n,...flatten(n.children)]) }
export const navigation = computed(() => flatten(context.value?.menus ?? []).filter(n => n.routeKey && allowed(n.routeKey)))
export const emptyMessage = computed(() => !context.value?.roles.length ? '尚未分配角色'
  : !context.value.permissions.length ? '当前角色没有可用权限' : '当前没有可见菜单')
