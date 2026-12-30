import { computed, ref, shallowRef } from 'vue'
import { api } from '../client'
import { message } from '../../utils/oss/error'
import type { CursorQuery } from '../../types/common'
import type { Page } from '../../types/oss/common'

export function oss<T>(path:string,method='GET',data?:unknown,etag?:string) {
  return api<T>(path,method,data,etag,'oss')
}

export function useList<T extends Page<unknown>, Q extends CursorQuery>(request: (query: Partial<Q>) => Promise<T>) {
  const result=shallowRef<T>(), busy=ref(false), error=ref(''), notice=ref('')
  const page=ref(1)
  const cursors=['']
  let serial=0, filters: Partial<Q> = {}
  async function load(next: Partial<Q> | number = 1) {
    const ticket=++serial
    const index=typeof next==='number'?next:1
    const args=typeof next==='number'?filters:next
    const query = { ...args }
    if (index > 1) query.cursor = cursors[index - 1]
    busy.value=true
    error.value=''
    try {
      const data=await request(query)
      if(ticket!==serial)return
      result.value=data
      page.value=index
      filters=args
      cursors.length=index
      if(data.nextCursor)cursors.push(data.nextCursor)
    } catch(e) { if(ticket===serial)error.value=message(e) }
    finally { if(ticket===serial)busy.value=false }
  }
  return {result,busy,error,notice,page,load,hasNext:computed(()=>!!result.value?.nextCursor)}
}
