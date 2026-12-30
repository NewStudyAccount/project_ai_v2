import { beforeEach,afterEach,it,expect,vi } from 'vitest'
import { mount,flushPromises,enableAutoUnmount } from '@vue/test-utils'
import { context, allowed, canWrite, routeAccess, tabs } from '../stores/workspace'
import type { Context } from '../types/workspace'
import { refresh } from '../api/client'
import { format } from '../utils/system/display'
import { getDictionary } from '../api/system/dictionary'
import { lookup, loadFields, useDictionary, fields, invalidate } from '../stores/system/dictionary'
import type { Head, Option, Detail, View } from '../types/system/dictionary'
import DictionaryPage from '../views/system/dictionary/DictionaryPage.vue'
import DictionaryEditor from '../views/system/dictionary/DictionaryEditor.vue'
import DictChoice from '../components/dictionary/DictChoice.vue'
import DictTag from '../components/dictionary/DictTag.vue'

vi.mock('../stores/session',async()=>({epoch:(await import('vue')).ref(0),token:async()=>'test',clearSession:vi.fn()}))
enableAutoUnmount(afterEach)
const id='202612270905030042'
const itemId='202612270905030043'
const head:Head={id,name:'评级',code:'contact.level',origin:'BUSINESS',description:null,enabled:true,structure:'FLAT',defaultItemId:itemId,version:'1'}
const first:Option={value:'01',label:'甲',enabled:true,sort:1,color:'green',parent:null,remark:null}
const second:Option={...first,value:'1',label:'乙',sort:2,enabled:false}
const view:View={field:'customer.profile.grade',code:head.code,version:'1',defaultValue:first.value,structure:'FLAT',items:[second,first]}
const detail:Detail={head,items:[{id:itemId,option:first}]}
const member:Context={memberId:id,roles:['ADMIN'],permissions:['sys.dictionary.read','sys.dictionary.write','sys.audit.read'],policyVersion:'1',directory:false,menus:[]}
const fetcher=vi.fn()
const response=(body:unknown,status=200)=>({status,ok:status===200,json:async()=>body,headers:new Headers()})
beforeEach(()=>{
  vi.stubGlobal('fetch',fetcher)
  context.value={...member}
  HTMLDialogElement.prototype.showModal=function(){this.open=true}
  HTMLDialogElement.prototype.close=function(){this.open=false;this.dispatchEvent(new Event('close'))}
})
afterEach(()=>{context.value=undefined;fetcher.mockReset();vi.unstubAllGlobals()})

it('合并批读，账号变化和失效通知使迟到结果作废',async()=>{
  let finish!:(v:unknown)=>void
  fetcher.mockImplementationOnce(()=>new Promise(r=>finish=r))
  const one=loadFields([view.field]),two=loadFields([view.field])
  await flushPromises()
  expect(fetcher).toHaveBeenCalledTimes(1)
  invalidate()
  fetcher.mockResolvedValueOnce(response([{...view,version:'2',items:[{...first,label:'新'}]}]))
  await loadFields([view.field])
  finish(response([view]))
  await Promise.all([one,two])
  expect(lookup(view.field,'01')?.label).toBe('新')
  context.value={...member,memberId:itemId}
  expect(lookup(view.field,'01')).toBeUndefined()
  fetcher.mockResolvedValueOnce(response({head:{...head,defaultItemId:Number(itemId)}}))
  await expect(getDictionary(id)).rejects.toThrow('记录标识无效')
})

it('重新聚焦与跨标签通知复核最新版本，依赖失败不清空原值',async()=>{
  fetcher.mockResolvedValue(response([view]))
  let data!:ReturnType<typeof useDictionary>
  const w=mount({setup:()=>{data=useDictionary(view.field);return data},template:'<div>{{error}}</div>'})
  await flushPromises()
  expect(data.view.value?.version).toBe('1')
  const other=new BroadcastChannel('scaffold-app.dictionary')
  try {
    fetcher.mockResolvedValueOnce(response([{...view,version:'2'}]))
    other.postMessage('invalidate')
    await vi.waitFor(()=>expect(data.view.value?.version).toBe('2'))
  } finally {other.close()}
  fetcher.mockResolvedValueOnce(response({message:'不可用'},503))
  window.dispatchEvent(new Event('focus'))
  await flushPromises()
  expect(w.text()).toContain('不可用')
  const field=mount(DictChoice,{props:{modelValue:'01',view:data.view.value}})
  expect(field.get('select').attributes('disabled')).toBeDefined()
  expect(field.emitted('update:modelValue')).toBeUndefined()
})

it('同值按字段解析，五个绑定保留原值和自由文本',async()=>{
  const samples=['true','CUSTOM','NORMAL','BUTTON','SUCCESS']
  const rows=Object.values(fields).map((field,i)=>({...view,field,items:[{...first,label:String(i),value:samples[i]}]}))
  fetcher.mockResolvedValueOnce(response(rows.sort((a,b)=>a.field<b.field?-1:1)))
  await loadFields(Object.values(fields))
  Object.values(fields).forEach((f,i)=>expect(lookup(f,samples[i])?.label).toBe(String(i)))
  expect(lookup(fields.member,true)?.value).toBe('true')
  expect(format('name','NORMAL')).toBe('NORMAL')
  expect(format('code','ACTIVE')).toBe('ACTIVE')
})

it('下拉、单选、多选和标签保留前导零，旧值只回显',async()=>{
  const single=mount(DictChoice,{props:{view,initial:true}})
  expect(single.emitted('update:modelValue')).toEqual([['01']])
  expect(single.findAll('option')).toHaveLength(2)
  const history=mount(DictChoice,{props:{view,history:true,modelValue:'1',initial:true}})
  expect(history.text()).toContain('乙（已停用）')
  expect(history.emitted('update:modelValue')).toBeUndefined()
  const radio=mount(DictChoice,{props:{view,mode:'radio',modelValue:''}})
  await radio.get('input').setValue()
  expect(radio.emitted('update:modelValue')).toEqual([['01']])
  const multi=mount(DictChoice,{props:{view:{...view,items:[first,{...second,enabled:true}]},mode:'multiple',modelValue:[]}})
  await multi.get('select').setValue(['01','1'])
  expect(multi.emitted('update:modelValue')).toEqual([[['01','1']]])
  const tag=mount(DictTag,{props:{value:'<unknown>',showState:true}})
  expect(tag.text()).toContain('未匹配')
  expect(tag.find('unknown').exists()).toBe(false)
})

it('级联只提交可用叶子，停用路径不可选择',async()=>{
  const w=mount(DictChoice,{props:{mode:'cascade',view:{...view,structure:'TREE',items:[
    first,{...second,enabled:true,parent:'01'},{...first,value:'x',parent:'1'},{...first,value:'y',enabled:false}
  ]}}})
  expect(w.findAll('option')).toHaveLength(2)
  await w.get('select').setValue('01')
  await w.findAll('select')[1].setValue('1')
  await w.findAll('select')[2].setValue('x')
  expect(w.emitted('update:modelValue')?.at(-1)).toEqual(['x'])
})

it('只读深链无需可见菜单，撤权时关闭标签并阻止管理操作',async()=>{
  context.value={...member,roles:[],permissions:['sys.dictionary.read']}
  expect(allowed('dictionary')).toBe(true)
  expect(canWrite('dictionary.write')).toBe(false)
  expect(routeAccess('dictionary')).toBe(true)
  tabs.value=['dictionary']
  fetcher.mockResolvedValueOnce(response({...member,roles:[],permissions:[],policyVersion:'2'}))
  await refresh()
  expect(tabs.value).toEqual([])
  expect(routeAccess('dictionary')).toBe('/denied')
})

function listApi(){
  fetcher.mockImplementation(async(url:string)=>{
    if(url.endsWith('/references'))return response({available:false,total:null,bindings:1,counts:[],positions:[]})
    if(url.endsWith(id))return response(detail)
    return response({items:[head]})
  })
}
it('列表加载失败后重试、空筛选、引用不可核验与受限操作',async()=>{
  context.value={...member,permissions:['sys.dictionary.read'],roles:[]}
  listApi()
  fetcher.mockResolvedValueOnce(response({message:'断开'},503))
  const w=mount(DictionaryPage)
  await flushPromises()
  expect(w.text()).toContain('断开')
  await w.get('[role=alert] button').trigger('click')
  await flushPromises()
  expect(w.text()).toContain('引用暂时无法核验')
  expect(w.text()).not.toContain('变更记录')
  expect(w.text()).not.toContain('新建字典')
  await w.get('input[aria-label="搜索标签或值"]').setValue('不存在')
  expect(w.text()).toContain('没有匹配的字典项')
})
it('空库和未配置字典项分别提示',async()=>{
  fetcher.mockResolvedValueOnce(response({items:[]}))
  const w=mount(DictionaryPage)
  await flushPromises()
  expect(w.text()).toContain('暂无字典')
  listApi()
  fetcher.mockResolvedValueOnce(response({items:[head]})).mockResolvedValueOnce(response({...detail,items:[]}))
  await w.get('.heading button').trigger('click')
  await flushPromises()
  expect(w.text()).toContain('还没有字典项')
})
it('过期重读保留草稿，防重复提交并使用最新版本',async()=>{
  const w=mount(DictionaryEditor)
  await w.vm.open('update',detail,detail.items[0])
  await w.get('input').setValue('新标签')
  await w.findAll('textarea').at(-1)!.setValue('业务调整')
  await w.get('form').trigger('submit')
  expect(w.text()).toContain('新标签')
  fetcher.mockResolvedValueOnce(response({message:'版本过期'},412)).mockResolvedValueOnce(response({...detail,head:{...head,version:'2'}}))
  await Promise.all([w.get('.confirm form').trigger('submit'),w.get('.confirm form').trigger('submit')])
  await flushPromises()
  expect(fetcher).toHaveBeenCalledTimes(2)
  expect(w.text()).toContain('版本已从 1 变为 2')
  expect(w.get('input').element.value).toBe('新标签')
  expect(w.findAll('textarea').at(-1)!.element.value).toBe('业务调整')
  await w.get('form').trigger('submit')
  fetcher.mockResolvedValueOnce(response({id,version:'3'}))
  await w.get('.confirm form').trigger('submit')
  await flushPromises()
  expect(fetcher.mock.calls[2][1].headers.get('If-Match')).toBe('"2"')
  expect(w.emitted('saved')).toEqual([[id]])
})

it.each([409,503])('字典写入 %i 时保留输入且不自动重放',async(status)=>{
  const w=mount(DictionaryEditor)
  await w.vm.open('add',detail)
  await w.findAll('input')[0].setValue('丙')
  await w.findAll('input')[1].setValue('03')
  await w.findAll('textarea').at(-1)!.setValue('确认')
  await w.get('form').trigger('submit')
  fetcher.mockResolvedValueOnce(response({message:'保存失败',traceId:'trace'},status))
  await w.get('.confirm form').trigger('submit')
  await flushPromises()
  expect(w.text()).toContain('trace')
  expect(w.get('input').element.value).toBe('丙')
  expect(fetcher).toHaveBeenCalledTimes(1)
})

it('从实际字典管理页创建业务字典，刷新后页面定位新记录',async()=>{
  listApi()
  const w=mount(DictionaryPage)
  await flushPromises()
  const create=w.findAll('button').find(b=>b.text().includes('新建字典'))!
  await create.trigger('click')
  await flushPromises()
  const form=w.get('dialog[open] form')
  await form.findAll('input')[0].setValue('评级')
  await form.findAll('input')[1].setValue('contact.level')
  await form.findAll('textarea').at(-1)!.setValue('建立分级')
  await form.trigger('submit')
  fetcher.mockResolvedValueOnce(response({id,version:'1'}))
  await w.get('.confirm[open] form').trigger('submit')
  await flushPromises()
  const write=fetcher.mock.calls.find(([,init])=>init.method==='POST')!
  expect(write[0]).toMatch(/dictionaries$/)
  expect(JSON.parse(write[1].body)).toMatchObject({name:'评级',code:'contact.level',reason:'建立分级'})
  expect(w.text()).toContain('变更已保存')
  expect(w.findAll('dialog[open]')).toHaveLength(0)
})
it('导入只提交确认过的追加数据，拒绝数字值',async()=>{
  const w=mount(DictionaryEditor)
  await w.vm.open('import',detail)
  const [raw,reason]=w.findAll('textarea')
  await raw.setValue('[{"value":22,"label":"丙"}]')
  await reason.setValue('导入')
  await w.get('form').trigger('submit')
  expect(w.text()).toContain('第 1 项')
  expect(fetcher).not.toHaveBeenCalled()
  await raw.setValue('[{"value":"02","label":"丙"}]')
  await w.get('form').trigger('submit')
  fetcher.mockResolvedValueOnce(response({id,version:'2'}))
  await w.get('.confirm form').trigger('submit')
  await flushPromises()
  expect(fetcher.mock.calls[0][0]).toContain('/'+id+'/import')
  expect(JSON.parse(fetcher.mock.calls[0][1].body)).toEqual({items:[{value:'02',label:'丙'}],reason:'导入'})
})
it('停用历史值在多选改动后不会静默丢失',async()=>{
  const w=mount(DictChoice,{props:{mode:'multiple',modelValue:['1'],view}})
  await w.get('select').setValue(['01'])
  expect(w.emitted('update:modelValue')?.at(-1)).toEqual([['1','01']])
})
