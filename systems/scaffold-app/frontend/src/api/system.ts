import type { StandardKey as Key } from '../router/pages'
import { api, type List } from './client'

export const resources:Record<Key,string> = {
  member:'/members', role:'/roles', permission:'/permissions', menu:'/menus', audit:'/audit',
}

export async function collect<T>(path:string) {
  const result:T[]=[]
  let cursor:string|undefined
  do {
    const res:List<T>=await api(path+'?limit=100'+(cursor?'&cursor='+encodeURIComponent(cursor):''))
    result.push(...res.items)
    cursor=res.nextCursor
  } while(cursor)
  return result
}
