import { beforeEach,afterEach,describe,expect,it,vi } from 'vitest'
import { mount,flushPromises,enableAutoUnmount } from '@vue/test-utils'
import { nextTick,ref } from 'vue'
import GrantTree from '../views/system/role/GrantTree.vue'
import MenuForm from '../views/system/menu/MenuForm.vue'
import MemberPage from '../views/system/member/MemberPage.vue'
import PermissionPage from '../views/system/permission/PermissionPage.vue'
import AuditPage from '../views/system/audit/AuditPage.vue'
import MemberEditor from '../views/system/member/MemberEditor.vue'
import MenuEditor from '../views/system/menu/MenuEditor.vue'
import RoleEditor from '../views/system/role/RoleEditor.vue'
import HomePage from '../views/home/HomePage.vue'
import ProfilePage from '../views/profile/ProfilePage.vue'
import type { Rule } from '../types/system/role'
import { difference, scoped } from '../utils/system/permission'
import { api, refresh, policyNotice } from '../api/client'
import { context, emptyMessage, tabs, allowed, canWrite, routeAccess } from '../stores/workspace'
import type { Context } from '../types/workspace'
import type { Node } from '../types/system/menu'
import { pages } from '../router/pages'

vi.mock('../stores/session',async()=>({epoch:(await import('vue')).ref(0),profile:(await import('vue')).ref('张三'),token:async()=>'synthetic',clearSession:vi.fn()}))
vi.mock('vue-router',()=>({useRouter:()=>({currentRoute:{value:{query:{}}},push:vi.fn()})}))
enableAutoUnmount(afterEach)
const query='sys.member.read'
const admin='sys.member.add'
const code='reports.test.print'
const button:Node={id:'3',name:'打印',nodeType:'BUTTON',pageId:'2',sortNo:2,children:[],visible:false,permissionCode:code,selectable:true}
const page:Node={...button,id:'2',nodeType:'PAGE',name:'成员管理',routeKey:'member',permissionCode:query,pageId:undefined,
  children:[button,{...button,id:'4',name:'添加成员',adminOnly:true,selectable:false,permissionCode:admin}]}
const group:Node={id:'1',name:'管理',nodeType:'DIRECTORY',visible:true,sortNo:1,children:[page]}
const me:Context={memberId:'9007199254740993',permissions:[query,admin],menus:[group],roles:['ADMIN'],policyVersion:'1',directory:false}
function response(body:unknown,status=200) {
  return {ok:status===200,status,json:async()=>body,headers:new Headers()}
}
const fetcher=vi.fn()
beforeEach(()=>{
  vi.stubGlobal('fetch',fetcher)
  context.value={...me}
  HTMLDialogElement.prototype.showModal=function(){this.open=true}
  HTMLDialogElement.prototype.close=function(){this.open=false;this.dispatchEvent(new Event('close'))}
})
afterEach(()=>{fetcher.mockReset();vi.unstubAllGlobals()})

describe('权限上下文',()=>{
  it('初始角色仅可进入基础页面，核验失败清空缓存',async()=>{
    context.value={...me,roles:['DEFAULT'],permissions:['sys.home.read','sys.profile.read']}
    expect(allowed('home')&&allowed('profile')).toBe(true)
    expect(routeAccess('member')).toBe('/denied')
    expect(canWrite('member.add')).toBe(false)
    tabs.value=['home']
    fetcher.mockResolvedValueOnce(response({},503))
    await refresh()
    expect(context.value).toBeUndefined()
    expect(tabs.value).toEqual([])
  })
  it('三种空态与深链权限相互独立',()=>{
    context.value={...me,roles:[],permissions:[],menus:[]}
    expect(emptyMessage.value).toBe('尚未分配角色')
    context.value={...me,permissions:[],menus:[]}
    expect(emptyMessage.value).toBe('当前角色没有可用权限')
    context.value={...me,roles:['READER'],menus:[]}
    expect(emptyMessage.value).toBe('当前没有可见菜单')
    expect(allowed('member')).toBe(true)
    expect(routeAccess('member')).toBe(true)
    expect(routeAccess('audit')).toBe('/denied')
    expect(canWrite('member.add')).toBe(false)
  })
  it('乱序结果不恢复失权标签，拒绝本人请求时停止',async()=>{
    tabs.value=['member']
    let resolve!:(r:unknown)=>void
    fetcher.mockReturnValueOnce(new Promise(r=>{resolve=r}))
    const first=refresh()
    await flushPromises()
    fetcher.mockResolvedValueOnce(response({...me,policyVersion:'2',permissions:[]}))
    await refresh()
    resolve(response(me))
    await first
    expect(tabs.value).toEqual([])
    expect(context.value?.policyVersion).toBe('2')
    fetcher.mockResolvedValueOnce(response({},403))
    await refresh()
    expect(context.value).toBeUndefined()
    expect(fetcher).toHaveBeenCalledTimes(3)
  })
  it('写入失败不重放',async()=>{
    for (const s of [409,412,503]) {
      fetcher.mockResolvedValueOnce(response({message:'冲突',traceId:'link'},s))
      await expect(api('/roles','PUT',{reason:'操作'},'2')).rejects.toMatchObject({status:s})
    }
    expect(fetcher).toHaveBeenCalledTimes(3)
    expect(fetcher.mock.calls[0][1].headers.get('If-Match')).toBe('"2"')
  })
})

describe('配置权限',()=>{
  it('按钮联动、目录半选与锁定项',async()=>{
    const model=ref<Rule[]>([])
    const w=mount(GrantTree,{props:{nodes:[group],readonly:false,modelValue:model.value,
      'onUpdate:modelValue':(r:Rule[])=>{model.value=r;void w.setProps({modelValue:r})}}})
    const inputs=w.findAll('input')
    await inputs[1].setValue(true)
    expect(model.value).toEqual([scoped(query)])
    expect(inputs[0].element.indeterminate).toBe(true)
    await inputs[0].setValue(true)
    expect(model.value).toEqual([scoped(query),scoped(code)])
    expect(inputs[3].element.disabled).toBe(true)
    await inputs[2].setValue(false)
    expect(model.value).toEqual([scoped(query)])
    await inputs[2].setValue(true)
    await inputs[1].setValue(false)
    expect(model.value).toEqual([])
    expect(difference(['A','B'],['A','C'])).toContain('移除　B')
  })
  it('固定角色和范围只读',()=>{
    const w=mount(GrantTree,{props:{nodes:[{...page,scopes:['ALL','SELF']}],readonly:true,modelValue:[scoped(query)]}})
    expect(w.findAll('input').every(i=>i.element.disabled)).toBe(true)
    expect(w.get('select').attributes('disabled')).toBeDefined()
  })
  it('菜单草稿相互隔离，页面候选为空',async()=>{
    const w=mount(MenuForm,{props:{nodes:[group],pages:[]}})
    await w.get('input').setValue('业务')
    await w.get('select').setValue('PAGE')
    expect(w.vm.missing).toBe(true)
    await w.get('select').setValue('BUTTON')
    await w.findAll('select')[1].setValue('2')
    await w.findAll('input')[0].setValue('打印')
    await w.findAll('input')[1].setValue(code)
    expect(w.vm.data()).toEqual({nodeType:'BUTTON',pageId:'2',name:'打印',sortNo:10,permissionCode:code})
    await w.get('select').setValue('DIRECTORY')
    expect(w.vm.data().name).toBe('业务')
  })
  it('目录关闭时不允许添加',async()=>{
    fetcher.mockImplementation(async(url:string)=>url.endsWith('/dictionaries/options')
      ?response([{field:'sys.member.enabled',code:'system.member_status',version:'1',items:[]}]):response({items:[]}))
    const w=mount(MemberPage,{props:{page:pages[0]}})
    await flushPromises()
    expect(w.text()).toContain('未开通目录')
    expect(w.get('.heading button').attributes('disabled')).toBeDefined()
  })
  it('删除冲突可定位角色，不重放，保留原因',async()=>{
    context.value={...me,permissions:[...me.permissions,'sys.role.grant','sys.menu.write']}
    const w=mount(MenuEditor,{props:{nodes:[group],pages:[],version:'3'}})
    await w.vm.open({...button},'delete')
    await nextTick()
    await w.get('textarea').setValue('移除打印')
    await w.get('form').trigger('submit')
    fetcher.mockResolvedValueOnce(response({message:'存在引用',conflicts:[{name:'报表',roleType:'CUSTOM',enabled:false,id:'8'}]},409))
    await w.get('.confirm form').trigger('submit')
    await flushPromises()
    expect(w.text()).toContain('配置权限')
    expect(w.get('textarea').element.value).toBe('移除打印')
    expect(fetcher).toHaveBeenCalledTimes(1)
  })
})

it('其他标签页只发送新版本通知',async()=>{
  await policyNotice('1')
  await policyNotice({token:'invalid'})
  expect(fetcher).not.toHaveBeenCalled()
  fetcher.mockResolvedValueOnce(response({...me,policyVersion:'2',roles:[],permissions:[]}))
  await policyNotice('2')
  expect(fetcher).toHaveBeenCalledTimes(1)
  expect(context.value?.roles).toEqual([])
})
it.each(['permission','audit'] as const)('只读列表 %s 查询与筛选',async(key)=>{
  fetcher.mockImplementation(async(url:string,init:RequestInit)=>url.endsWith('/dictionaries/options')
    ?response([{field:JSON.parse(String(init.body)).fields[0],code:'system.test',version:'1',items:[]}])
    :response({items:[]}))
  const page=pages.filter(p=>p.key==='permission'||p.key==='audit').find(p=>p.key===key)!
  const w=mount(key==='permission' ? PermissionPage : AuditPage,{props:{page}})
  await flushPromises()
  await w.get('.filters input').setValue('report')
  await w.get('.filters').trigger('submit')
  await flushPromises()
  expect(fetcher.mock.calls.at(-1)?.[0]).toContain('=report')
  expect(w.find('.heading button').exists()).toBe(false)
  expect(w.text()).toContain('没有符合条件')
})
it('冲突需重读，重复点击只提交一次，保留草稿再确认',async()=>{
  const w=mount(MenuEditor,{props:{nodes:[group],pages:[],version:'3'}})
  await w.vm.open({...button},'delete')
  await nextTick()
  await w.get('textarea').setValue('已核实')
  await w.get('form').trigger('submit')
  fetcher.mockResolvedValueOnce(response({message:'冲突'},412)).mockResolvedValueOnce(response({items:[group],version:'4'}))
  await Promise.all([w.get('.confirm form').trigger('submit'),w.get('.confirm form').trigger('submit')])
  await flushPromises()
  expect(fetcher).toHaveBeenCalledTimes(2)
  expect(w.get('textarea').element.value).toBe('已核实')
  expect(w.text()).toContain('最新菜单')
  await w.get('form').trigger('submit')
  fetcher.mockResolvedValueOnce(response({id:'3'}))
  await w.get('.confirm form').trigger('submit')
  await flushPromises()
  expect(fetcher.mock.calls[2][1].headers.get('If-Match')).toBe('"4"')
  expect(w.emitted('saved')).toHaveLength(1)
})
describe('18 位相邻本地 ID 精度保护',()=>{
  const idA='202612270905030042'
  const idB='202612270905030043'
  const idC='202612270905030044'
  const idD='202612270905030045'

  it('api 按字符串接收嵌套与列表中的相邻 ID 并拒绝数字型 ID',async()=>{
    const valid={items:[{id:idA,version:'1'},{id:idB,version:'2'}]}
    fetcher.mockResolvedValueOnce(response(valid))
    await expect(api('/roles')).resolves.toEqual(valid)
    fetcher.mockResolvedValueOnce(response({items:[{id:202612270905030043}]}))
    await expect(api('/roles')).rejects.toThrow('记录标识无效')
  })

  it('Editor 选中相邻角色 ID 提交批量绑定并重查',async()=>{
    context.value={...me,memberId:idA,permissions:[...me.permissions,'sys.member.grant']}
    const member={id:idB,enabled:true,version:'1',roles:[],systemRole:'DEFAULT'}
    const roles=[
      {id:idA,code:'ADMIN',name:'内置管理员',roleType:'SYSTEM',enabled:true,version:'1'},
      {id:idC,code:'r44',name:'角色44',roleType:'CUSTOM',enabled:true,version:'2',memberCount:0,rules:[],tree:[]},
      {id:idD,code:'r45',name:'角色45',roleType:'CUSTOM',enabled:true,version:'3',memberCount:0,rules:[],tree:[]},
    ]
    fetcher
      .mockResolvedValueOnce(response(member))
      .mockResolvedValueOnce(response({items:roles}))
    const w=mount(MemberEditor)
    await w.vm.open(member,'binding')
    expect(w.text()).toContain('初始角色')
    expect(w.text()).not.toContain('内置管理员')
    await flushPromises()
    const checkboxes=w.findAll<HTMLInputElement>('input[type=checkbox]')
    await checkboxes[1]!.setValue(true)
    await w.get('textarea').setValue('仅分配角色45')
    await w.get('form').trigger('submit')
    fetcher.mockResolvedValueOnce(response({id:idB,version:'2'}))
    await w.get('.confirm form').trigger('submit')
    await flushPromises()
    expect(fetcher.mock.calls[2]![0]).toBe(`/api/scaffold-app/v1/system/members/${idB}/roles`)
    expect(JSON.parse(String(fetcher.mock.calls[2]![1].body))).toEqual({
      reason:'仅分配角色45',
      roles:[{id:idD,version:'3'}],
    })
  })

  it('MenuForm 与 GrantTree 保留相邻目录、页面与按钮 ID',async()=>{
    const pageA:Node={id:idA,name:'页面42',nodeType:'PAGE',routeKey:'member',parentId:idC,sortNo:1,visible:true,permissionCode:query,selectable:true,children:[]}
    const pageB:Node={id:idB,name:'页面43',nodeType:'PAGE',routeKey:'role',parentId:idD,sortNo:2,visible:true,permissionCode:'sys.role.read',selectable:true,children:[
      {id:'202612270905030046',name:'按钮46',nodeType:'BUTTON',pageId:idB,sortNo:1,visible:false,permissionCode:code,selectable:true,children:[]},
    ]}
    const dirA:Node={id:idC,name:'目录44',nodeType:'DIRECTORY',sortNo:1,visible:true,children:[pageA]}
    const dirB:Node={id:idD,name:'目录45',nodeType:'DIRECTORY',sortNo:2,visible:true,children:[pageB]}

    const mf=mount(MenuForm,{props:{nodes:[dirA,dirB],pages:[]}})
    await mf.get('select').setValue('DIRECTORY')
    await mf.findAll('select')[1]!.setValue(idD)
    await mf.get('input').setValue('子目录')
    expect(mf.vm.data()).toMatchObject({nodeType:'DIRECTORY',parentId:idD,name:'子目录'})

    await mf.get('select').setValue('BUTTON')
    await mf.findAll('select')[1]!.setValue(idB)
    await mf.findAll('input')[0]!.setValue('导出按钮')
    await mf.findAll('input')[1]!.setValue(code)
    expect(mf.vm.data()).toEqual({nodeType:'BUTTON',pageId:idB,name:'导出按钮',sortNo:10,permissionCode:code})

    const model=ref<Rule[]>([])
    const gt=mount(GrantTree,{props:{nodes:[dirA,dirB],readonly:false,modelValue:model.value,
      'onUpdate:modelValue':(r:Rule[])=>{model.value=r;void gt.setProps({modelValue:r})}}})
    // 勾选按钮 46 自动联动其所属相邻页面 idB（不误选 idA）
    const checks=gt.findAll('input[type=checkbox]')
    await checks[checks.length-1]!.setValue(true)
    expect(model.value).toEqual([scoped('sys.role.read'),scoped(code)])
  })
})

describe('内置角色与未决故障界面',()=>{
  it('首页和个人信息展示中心角色、附加角色与有效权限，无原型切换入口',()=>{
    const profileNode:Node={id:'202612270905030021',name:'个人信息',nodeType:'PAGE',routeKey:'profile',sortNo:2,visible:true,permissionCode:'sys.profile.read',children:[]}
    context.value={...me,roles:['DEFAULT','AUDITOR'],permissions:['sys.home.read','sys.profile.read'],menus:[profileNode]}
    const home=mount(HomePage,{global:{stubs:{RouterLink:{template:'<a><slot/></a>'}}}})
    expect(home.text()).toContain('个人信息')
    expect(home.text()).not.toContain('切换身份')
    const personal=mount(ProfilePage)
    expect(personal.text()).toContain('初始角色')
    expect(personal.text()).toContain('AUDITOR')
    expect(personal.text()).toContain('sys.home.read')
  })

  it('成员详情重读 503 失败时不展示旧缓存中的 ADMIN 角色，未决态冻结附加角色并提供核对继续',async()=>{
    context.value={...me,permissions:[...me.permissions,'sys.member.status','sys.member.grant']}
    const w=mount(MemberEditor)
    fetcher.mockResolvedValueOnce(response({message:'服务暂不可用'},503))
    await w.vm.open({id:'202612270905030042',enabled:true,version:'1',systemRole:'ADMIN',roles:[]},'detail')
    await flushPromises()
    expect(w.get('[role=alert]').text()).toContain('服务暂不可用')
    expect(w.text()).not.toContain('系统管理员')

    fetcher.mockResolvedValueOnce(response({id:'202612270905030042',enabled:true,version:'2',pendingEnabled:false,roles:[]}))
    await w.vm.open({id:'202612270905030042'},'detail')
    await flushPromises()
    expect(w.text()).toContain('等待确认停用，暂不能调整附加角色')
    expect(w.text()).toContain('核对并继续停用')
    expect(w.text()).toContain('未获授权')
    expect(w.findAll('button').some(b=>b.text()==='附加角色')).toBe(false)
  })

  it('DEFAULT 与 ADMIN 角色权限弹窗分别展示基础锁定提示与只读全权限说明',async()=>{
    context.value={...me,permissions:[...me.permissions,'sys.role.grant']}
    const baseTree:Node[]=[{
      id:'202612270905030020',name:'首页',nodeType:'PAGE',routeKey:'home',sortNo:1,visible:true,
      permissionCode:'sys.home.read',selectable:false,lockedReason:'基础功能',children:[],
    }]
    const w=mount(RoleEditor)
    fetcher.mockResolvedValueOnce(response({id:'202612270905030002',code:'DEFAULT',name:'初始角色',roleType:'SYSTEM',enabled:true,version:'1',rules:[scoped('sys.home.read')],tree:baseTree}))
    await w.vm.open({id:'202612270905030002'},'rules')
    await flushPromises()
    expect(w.text()).toContain('首页、个人信息始终保留')
    expect(w.text()).toContain('另含 1 项基础锁定')

    fetcher.mockResolvedValueOnce(response({id:'202612270905030001',code:'ADMIN',name:'系统管理员',roleType:'SYSTEM',enabled:true,version:'1',rules:[scoped('sys.home.read')],tree:baseTree}))
    await w.vm.open({id:'202612270905030001'},'rules')
    await flushPromises()
    expect(w.text()).toContain('自动拥有当前系统全部已启用权限及全部数据范围')
    expect(w.find('dialog:not(.confirm) footer').exists()).toBe(false)
  })
})

it('限流等待期间禁止发送新请求',async()=>{
  fetcher.mockResolvedValueOnce(response({},429))
  await expect(api('/members')).rejects.toMatchObject({status:429})
  await expect(api('/members')).rejects.toMatchObject({status:429})
  expect(fetcher).toHaveBeenCalledTimes(1)
})
