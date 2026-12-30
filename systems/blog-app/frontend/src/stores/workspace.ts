import { computed, ref, shallowRef, type Directive } from 'vue'
import { defineStore, storeToRefs } from 'pinia'
import { pinia } from './pinia'
import type { Key } from '../router/pages'
import { flatten } from '../utils/system/menu'
import type { Context } from '../types/workspace'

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
export const allowed = (key:string) =>
  key==='ossStorage' ? hasRole('ADMIN') && hasPermission('oss.storage.read')
  : key==='ossFile' ? hasPermission('oss.file.read')
  : key==='blogPost' || key==='blogPostReader' ? hasPermission('blog.post.read')
  : key==='blogPostNew' || key==='blogPostEdit' ? hasPermission('blog.post.write')
  : key==='blogCategory' ? hasPermission('blog.category.read')
  : key==='blogTag' ? hasPermission('blog.tag.read')
  : hasPermission('sys.'+key+'.read')
export function routeAccess(name:unknown) {
  if (context.value && name && !allowed(String(name))) return '/denied'
  return true
}
export const navigation = computed(() => flatten(context.value?.menus ?? []).filter(n => n.routeKey && allowed(n.routeKey)))
export const emptyMessage = computed(() => !context.value?.roles.length ? '尚未分配角色'
  : !context.value.permissions.length ? '当前角色没有可用权限' : '当前没有可见菜单')
