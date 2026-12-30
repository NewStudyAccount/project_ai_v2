import type { Color, Detail, Option, View } from '../../types/system/dictionary'

export const colors: Record<Color, string> = {blue:'蓝色', green:'绿色', amber:'橙色', red:'红色', violet:'紫色', gray:'灰色'}

export function ordered(items:Option[],parent:string|null=null):Option[] {
  const groups=new Map<string|null,Option[]>()
  for(const o of items){
    const group=groups.get(o.parent)??[]
    group.push(o)
    groups.set(o.parent,group)
  }
  function list(key:string|null):Option[]{
    return (groups.get(key)??[]).sort((a,b)=>a.sort-b.sort||(a.value<b.value?-1:a.value>b.value?1:0))
      .flatMap(o=>[o,...list(o.value)])
  }
  return list(parent)
}
export function lineage(items:Option[],node:Option) {
  const path=[node]
  while(path[0].parent && path.length<4) {
    const parent=items.find(o=>o.value===path[0].parent)
    if(!parent) break
    path.unshift(parent)
  }
  return path
}
export function selectable(items:Option[],o:Option) {
  return !items.some(i=>i.parent===o.value)&&lineage(items,o).every(i=>i.enabled)
}
export function asView(d:Detail):View {
  const {code,version,structure,defaultItemId,enabled}=d.head
  const options=d.items.map(i=>i.option)
  const items=options.map(o=>({...o,enabled:enabled&&lineage(options,o).every(i=>i.enabled)}))
  return {field:code,code,version,structure,items,
    defaultValue:enabled?d.items.find(i=>i.id===defaultItemId)?.option.value??null:null}
}
