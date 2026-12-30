import { api } from '../client'
import type { Reason, Result } from '../../types/common'
import type { AddMenu, EditMenu, MenuList, MenuResult } from '../../types/system/menu'

const path = '/menus'

export function listMenus() {
  return api<MenuList>(path)
}

export function createMenu(version: string, data: AddMenu) {
  return api<MenuResult>(path, 'POST', data, version)
}

export function updateMenu(id: string, version: string, data: EditMenu) {
  return api<Result>(path + '/' + id, 'PATCH', data, version)
}

export function deleteMenu(id: string, version: string, data: Reason) {
  return api<Result>(path + '/' + id, 'DELETE', data, version)
}
