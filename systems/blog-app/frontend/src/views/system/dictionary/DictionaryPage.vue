<script setup lang="ts">
import { computed,onMounted,onUnmounted,ref,watch } from 'vue'
import { canWrite, hasPermission } from '../../../stores/workspace'
import { format } from '../../../utils/system/display'
import {
  exportDictionary, getDictionary, getDictionaryReferences, listDictionaries, listDictionaryHistory,
} from '../../../api/system/dictionary'
import { asView, lineage, ordered, selectable } from '../../../utils/system/dictionary'
import { invalidate, revision } from '../../../stores/system/dictionary'
import type { Detail, Head, Entry, Option, References } from '../../../types/system/dictionary'
import type { Audit as History } from '../../../types/system/audit'
import DictChoice from '../../../components/dictionary/DictChoice.vue'
import DictTag from '../../../components/dictionary/DictTag.vue'
import DictionaryEditor from './DictionaryEditor.vue'

const editor=ref<InstanceType<typeof DictionaryEditor>>(),picker=ref<HTMLDialogElement>()
const itemDialog=ref<HTMLDialogElement>(),shown=ref<Entry>(),more=ref<HTMLDialogElement>()
const canManage=computed(()=>canWrite('dictionary.write'))
const canAudit=computed(()=>hasPermission('sys.audit.read'))
const all=ref<Head[]>([]),detail=ref<Detail>(),refs=ref<References>()
const history=ref<History[]>([]),cursor=ref(''),origin=ref(''),q=ref(''),term=ref(''),status=ref('')
const tab=ref('items'),page=ref(1),size=ref(10),selection=ref(''),stored=ref('')
const loading=ref(false),failure=ref(''),message=ref(''),historyBusy=ref(false),historyError=ref('')
const head=computed(()=>detail.value?.head)
const view=computed(()=>detail.value?asView(detail.value):undefined)
const editable=computed(()=>canManage.value&&head.value?.origin==='BUSINESS')
const types=computed(()=>all.value.filter(h=>(!origin.value||origin.value===h.origin)&&
  (h.name+' '+h.code).toLowerCase().includes(q.value.trim().toLowerCase())))
const tabs=computed(()=>[
  ['items','字典项',detail.value?.items.length],['refs','引用关系',refs.value?.positions.length],
  ['preview','使用预览'],...(canAudit.value?[['logs','变更记录']]:[]),
] as const)
const rows=computed(()=>{
  if(!detail.value||!view.value)return []
  const options=view.value.items
  const entries=new Map(detail.value.items.map(i=>[i.option.value,i]))
  return ordered(options).map(o=>({
    o,entry:entries.get(o.value)!,depth:lineage(options,o).length-1,
    leaf:!options.some(x=>x.parent===o.value),count:refs.value?.counts.find(c=>c.value===o.value)?.count,
  })).filter(r=>(!status.value||String(r.o.enabled)===status.value)&&
    (r.o.label+' '+r.o.value).toLowerCase().includes(term.value.trim().toLowerCase()))
})
const visible=computed(()=>rows.value.slice((page.value-1)*size.value,page.value*size.value))
watch([term,size,status],()=>page.value=1)
function state(o:Option){return o.enabled?'启用':'停用'}
const selected=computed(()=>view.value?.items.find(o=>o.value===selection.value))
const historical=computed(()=>view.value?.items.find(o=>o.value===stored.value))
const activeRow=computed(()=>rows.value.find(r=>r.entry.id===shown.value?.id))
const blocked=computed(()=>{
  const row=activeRow.value
  if(!row)return ''
  if(!row.leaf)return '请先移走下级选项'
  if(row.entry.id===head.value?.defaultItemId)return '请先取消默认'
  if(!refs.value?.available)return '暂时无法核验引用'
  return row.count?'仍有 '+row.count+' 条记录引用，请改用停用':''
})
const typeBlocked=computed(()=>detail.value?.items.length?'请先清空未退役项':!refs.value?.available?'暂时无法核验引用':
  refs.value.bindings?'请先解除字段绑定':'')
let seq=0,logSeq=0
const fail=(e:unknown)=>e instanceof Error?e.message:'加载失败，请重试'
async function fetchHistory(append=false){
  const id=head.value?.id
  if(!id||!canAudit.value)return
  const mine=++logSeq
  if(!append){history.value=[];cursor.value=''}
  historyBusy.value=true;historyError.value=''
  try{
    const list=await listDictionaryHistory(id, append ? cursor.value : undefined)
    if(mine!==logSeq)return
    history.value=append?[...history.value,...list.items]:list.items
    cursor.value=list.nextCursor||''
  }catch(e){if(mine===logSeq) historyError.value=fail(e)}
  finally{if(mine===logSeq)historyBusy.value=false}
}
function setTab(t:string){
  tab.value=t
  if(t==='logs')void fetchHistory()
}
async function load(prefer=head.value?.id,only=false){
  const mine=++seq
  logSeq++;loading.value=true;failure.value=''
  try{
    if(!only){
      const list:Head[]=[]
      let next=''
      do {
        const res=await listDictionaries({ limit: 100, cursor: next })
        if(mine!==seq)return
        list.push(...res.items);next=res.nextCursor||''
      }while(next)
      all.value=list.sort((a,b)=>a.origin.localeCompare(b.origin))
    }
    const id=all.value.find(h=>h.id===prefer)?.id??all.value[0]?.id
    if(!id){detail.value=undefined;refs.value=undefined;return}
    const [data,usage]=await Promise.all([getDictionary(id), getDictionaryReferences(id)])
    if(mine!==seq)return
    const changed=id!==head.value?.id
    detail.value=data;refs.value=usage
    if(changed||only){term.value='';status.value='';tab.value='items';page.value=1;history.value=[]}
    page.value=Math.max(1,Math.min(page.value,Math.ceil(rows.value.length/size.value)))
    selection.value=view.value?.defaultValue||''
    stored.value=(view.value?.items.find(o=>!o.enabled)??view.value?.items[0])?.value??''
    if(tab.value==='logs')void fetchHistory()
  }catch(e){if(mine===seq){failure.value=fail(e);detail.value=undefined;refs.value=undefined}}
  finally{if(mine===seq)loading.value=false}
}
function pickerRef(el:unknown){if(el instanceof HTMLDialogElement)picker.value=el}
function pick(id:string){picker.value?.close();message.value='';void load(id,true)}
function saved(id:string){
  message.value='变更已保存'
  origin.value='';q.value='';tab.value='items';page.value=1;term.value='';status.value=''
  invalidate(true)
  void load(id)
}
function show(entry:Entry){shown.value=entry;itemDialog.value?.showModal()}
function itemAction(mode:'remove'|'state'|'setDefault'|'update'|'add'){
  itemDialog.value?.close()
  void editor.value?.open(mode,detail.value,mode==='add'?undefined:shown.value,refs.value,
    mode==='add'?shown.value?.option.value:undefined)
}
function typeAction(mode:'copy'|'toggle'|'retire'){
  more.value?.close()
  void editor.value?.open(mode,detail.value,undefined,refs.value)
}
const clipboard=navigator.clipboard
async function copyCode(code:string){
  try{await clipboard.writeText(code);message.value='已复制字典编码'}
  catch{message.value='请选中编码手动复制'}
}
async function exportJson(){
  const h=head.value
  if(!h)return
  try{
    const data=await exportDictionary(h.id)
    const link=document.createElement('a')
    link.href=URL.createObjectURL(new Blob([JSON.stringify(data,null,2)],{type:'application/json'}))
    link.download=h.code+'.json';link.click();setTimeout(()=>URL.revokeObjectURL(link.href),1000)
    message.value='已导出 '+data.length+' 项，不含默认设置、绑定及历史。'
  }catch(e){failure.value=fail(e)}
}
function refresh(){if(!document.querySelector('dialog[open]'))void load()}
watch(revision,()=>{
  if(!loading.value)refresh()
  else if(!message.value)void load()
})
onMounted(()=>{void load();window.addEventListener('focus',refresh)})
onUnmounted(()=>{seq++;logSeq++;window.removeEventListener('focus',refresh)})
</script>

<template>
  <section class="screen dictionary">
    <div class="heading">
      <h1>数据字典</h1>
      <div class="actions"><button :disabled="loading" @click="load()">刷新</button>
        <button v-if="canManage" @click="editor?.open('create')">＋ 新建字典</button></div>
    </div>
    <p v-if="message" role="status">{{message}}</p>
    <p v-if="failure" role="alert">{{failure}} <button @click="load()">重试</button></p>
    <p v-if="loading" aria-live="polite">{{detail?'更新中…':'正在加载字典…'}}</p>
    <button class="pick" @click="picker?.showModal()">字典列表　/　{{head?.name??'选择字典'}}　⌄</button>
    <div class="layout">
      <component :is="target" v-for="target in ['section','dialog']" :key="target"
        :ref="pickerRef" class="library panel" aria-label="字典列表">
        <div class="heading"><h2>字典列表 <small>{{types.length}}</small></h2>
          <button v-if="target==='dialog'" class="text" @click="picker?.close()">关闭</button></div>
        <input v-model="q" type="search" placeholder="搜索名称或编码" aria-label="搜索字典名称或编码">
        <div class="segments">
          <button v-for="(label,key) in {'':'全部',BUSINESS:'业务',SYSTEM:'内置'}" :key="key"
            :aria-pressed="origin===key" @click="origin=key">{{label}}</button>
        </div>
        <div class="types">
          <template v-for="(d,i) in types" :key="d.id">
            <small v-if="types[i-1]?.origin!==d.origin">{{d.origin==='SYSTEM'?'系统内置 · 只读':'业务字典'}}</small>
            <button :aria-current="d.id===head?.id" @click="pick(d.id)">
              <svg width="17" height="17" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.75" stroke-linecap="round" aria-hidden="true">
                <path :d="d.structure==='TREE'?'M9 2h6v6H9zM2 16h6v6H2zM16 16h6v6h-6zM12 8v4M5 16v-4h14v4':'M8 5h13M8 12h13M8 19h13M3 5h.4M3 12h.4M3 19h.4'"/>
              </svg>
              <span>{{d.name}} <small v-if="!d.enabled">停用</small></span><code>{{d.code}}</code>
            </button>
          </template>
          <p v-if="!loading&&!types.length" class="empty">没有匹配的字典 <button class="text" @click="q='';origin=''">清除筛选</button></p>
        </div>
      </component>
      <div v-if="detail&&head&&view" class="panel body">
        <div class="heading">
          <div><div class="actions"><span class="emblem" aria-hidden="true"><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.75" stroke-linejoin="round"><path d="M5 22V4q4-3 8 0t7 0v10q-4 3-7 0t-8 0"/></svg></span><h2>{{head.name}}</h2><span class="badge" :class="{positive:head.enabled}">{{head.enabled?'启用':'停用'}}</span>
            <small>{{head.structure==='TREE'?'树形':'平级'}} · v{{head.version}}</small></div>
            <div class="actions"><code>{{head.code}}</code>
              <button v-if="clipboard" class="text copy" @click="copyCode(head.code)" aria-label="复制字典编码">复制</button></div></div>
          <div class="actions">
            <button v-if="editable" class="text" @click="editor?.open('edit',detail,undefined,refs)">编辑字典</button>
            <button aria-label="更多字典操作" @click="more?.showModal()">•••</button>
          </div>
        </div>
        <p v-if="head.description">{{head.description}}</p>
        <div class="sections">
          <button v-for="t in tabs" :key="t[0]" :aria-pressed="tab===t[0]" @click="setTab(t[0])">
            {{t[1]}} <span v-if="t[2]!=null" class="badge">{{t[2]}}</span>
          </button>
        </div>
        <p v-if="head.origin==='SYSTEM'" class="hint">系统内置 · 由程序管理，禁止直接修改。{{canManage?'可从更多操作复制为业务字典。':''}}</p>
        <p v-else-if="!head.enabled" class="hint">整套字典已停用，新表单无可选项，保留历史回显。</p>
        <p v-if="refs&&!refs.available" role="alert">引用暂时无法核验，禁止删除或转为父项。</p>
        <template v-if="tab==='items'">
          <div class="tools actions">
            <input v-model="term" type="search" placeholder="搜索标签或值" aria-label="搜索标签或值">
            <select v-model="status" aria-label="按状态筛选">
              <option value="">全部状态</option><option value="true">启用</option><option value="false">停用</option>
            </select>
            <div class="actions">
              <template v-if="editable">
                <button @click="editor?.open('import',detail,undefined,refs)">批量导入</button>
                <button class="primary" @click="editor?.open('add',detail,undefined,refs)">＋ 新增字典项</button>
              </template>
              <button v-else @click="exportJson">导出 JSON</button>
            </div>
          </div>
          <div v-if="visible.length" class="table-wrap">
            <table><thead><tr><th>排序</th><th>标签</th><th>字典值</th><th>引用数</th><th>状态</th><th>操作</th></tr></thead>
              <tbody><tr v-for="r in visible" :key="r.entry.id">
                <td data-label="排序">{{r.o.sort}}</td>
                <td data-label="标签"><span :style="{paddingLeft:r.depth*12+'px'}">{{r.depth?'↳ ':''}}</span><DictTag :option="r.o"/>
                  <small v-if="head.defaultItemId===r.entry.id" class="default">默认</small></td>
                <td data-label="字典值"><code>{{r.o.value}}</code></td>
                <td data-label="引用数"><button v-if="r.count!=null" class="text" @click="setTab('refs')">{{r.count}}</button><span v-else>—</span></td>
                <td data-label="状态"><span class="state" :class="{on:r.o.enabled}">{{state(r.o)}}</span></td>
                <td data-label="操作">
                  <button v-if="editable" class="text" @click="editor?.open('update',detail,r.entry,refs)">编辑</button>
                  <button class="text" :aria-label="r.o.label+'详情与操作'" @click="show(r.entry)">{{editable?'更多':'详情'}}</button>
                </td>
              </tr></tbody>
            </table>
          </div>
          <div v-else class="empty">{{detail.items.length?'没有匹配的字典项':'还没有字典项'}}
            <button v-if="term||status" class="text" @click="term='';status=''">清除筛选</button>
          </div>
          <footer>
            <small>共 {{rows.length}} 项</small>
            <div class="actions"><select v-model.number="size" aria-label="每页条数"><option v-for="n in [5,10,20,50]" :value="n" :key="n">{{n}} 条 / 页</option></select>
              <button :disabled="page===1" @click="page--">上一页</button>{{page}}<button :disabled="page*size>=rows.length" @click="page++">下一页</button></div>
          </footer>
        </template>
        <div v-else-if="tab==='refs'&&refs" class="stack">
          <p>共 {{refs.bindings}} 个字段，{{refs.positions.length}} 个使用位置。{{head.origin==='SYSTEM'?'系统内置项不统计业务记录。':refs.available?'去重后共 '+refs.total+' 条记录。':'引用数未知。'}}</p>
          <div v-for="pos in refs.positions" :key="pos" class="hint">{{pos}}</div>
          <p v-if="!refs.bindings" class="empty">暂无字段绑定</p>
          <div v-for="c in refs.counts" :key="c.value" class="actions"><code>{{c.value}}</code>　{{c.count}} 条引用</div>
        </div>
        <div v-else-if="tab==='preview'" class="sample">
          <section class="stack"><h3>新建表单</h3><label>{{head.name}}
            <DictChoice :key="view.code" v-model="selection" :view="view" :mode="view.structure==='TREE'?'cascade':'select'" initial/>
          </label>
            <div v-if="selected"><DictTag :option="selected"/>　<code>{{selection}}</code></div>
            <small>仅可选择启用的末级选项，保存字典值。</small></section>
          <section class="stack"><h3>历史记录</h3><label>已保存的字典值<input v-model="stored" maxlength="64"></label>
            <div><DictTag :value="stored" :option="historical" show-state/></div><small>停用后保留标签，未知值原文显示。</small></section>
        </div>
        <div v-else-if="tab==='logs'&&canAudit" class="stack">
          <p v-if="historyError" role="alert">{{historyError}} <button @click="fetchHistory()">重试</button></p>
          <p v-else-if="!history.length&&!historyBusy">暂无变更记录</p>
          <article v-for="l in history" :key="l.id"><b>{{l.actionCode}}</b> · {{l.outcome}} · {{format('createdAt',l.createdAt)}}
            <p>操作人 {{l.actorId||'系统'}}　原因 {{l.reason}}</p>
            <details><summary>查看变更差异</summary><pre class="preview">{{JSON.stringify(l.detail,null,2)}}</pre></details>
          </article>
          <p v-if="historyBusy">加载中…</p><button v-else-if="cursor" @click="fetchHistory(true)">加载更多</button>
        </div>
      </div>
      <p class="empty panel" v-else-if="!loading&&!failure">暂无字典</p>
    </div>
    <dialog ref="more" class="confirm" aria-label="字典操作"><div class="stack box">
      <h2>字典操作</h2>
      <button @click="more?.close();exportJson()">导出 JSON</button>
      <button v-if="canManage" @click="typeAction('copy')">复制为业务字典</button>
      <template v-if="editable">
        <button @click="typeAction('toggle')">{{head?.enabled?'停用':'启用'}}字典</button>
        <button class="remove" :disabled="!!typeBlocked" @click="typeAction('retire')">删除字典</button>
        <small v-if="typeBlocked">{{typeBlocked}}</small>
      </template>
      <button @click="more?.close()">取消</button>
    </div></dialog>
    <dialog ref="itemDialog" aria-label="字典项详情"><div v-if="shown&&head&&view" class="stack box">
      <div class="heading"><h2>字典项详情</h2><button class="text" @click="itemDialog?.close()">关闭</button></div>
      <dl><dt>显示标签</dt><dd><DictTag :option="shown.option"/></dd>
        <dt>字典值</dt><dd>{{shown.option.value}}</dd><dt>路径</dt><dd>{{lineage(view.items,shown.option).map(i=>i.label).join(' / ')}}</dd>
        <dt>排序</dt><dd>{{shown.option.sort}}</dd><dt>自身状态</dt><dd>{{state(shown.option)}}</dd>
        <dt>引用数</dt><dd>{{activeRow?.count??'—'}}</dd><dt>备注</dt><dd>{{shown.option.remark||'—'}}</dd></dl>
      <template v-if="editable&&activeRow">
        <button @click="itemAction('update')">编辑字典项</button>
        <button v-if="head.structure==='TREE'&&activeRow.depth<2&&!activeRow.count&&activeRow.o.enabled&&refs?.available&&head.defaultItemId!==shown.id" @click="itemAction('add')">新增子项</button>
        <button v-if="selectable(view.items,activeRow.o)" @click="itemAction('setDefault')">{{head.defaultItemId===shown.id?'取消默认':'设为默认'}}</button>
        <button @click="itemAction('state')">{{shown.option.enabled?'停用':'启用'}}</button>
        <button class="remove" :disabled="!!blocked" @click="itemAction('remove')">删除字典项</button>
        <small v-if="blocked">{{blocked}}</small>
      </template>
    </div></dialog>
    <DictionaryEditor v-if="canManage" ref="editor" @saved="saved"/>
  </section>
</template>

<style scoped>
.layout{display:grid;grid-template-columns:clamp(224px,20vw,288px) minmax(0,1fr);gap:20px;align-items:start}
.panel{border:1px solid var(--ui-divider);min-width:0}
.library{padding:18px 14px}
.copy{font-size:12px}.library .heading,.body .heading{margin-bottom:12px}
.library h2{font-size:16px}
.library input,.pick{width:100%}
.library .heading,.library>input{padding-inline:8px}
.library small,.state,code{font-size:13px;color:var(--ui-muted)}
code{overflow-wrap:anywhere;font:13px/20px ui-monospace,Consolas,monospace}
.segments,.sections{display:flex;gap:4px}
.segments{background:var(--ui-canvas);border-radius:8px;margin:12px 0;padding:3px}
.segments button,.sections button,.types button{background:none;border:0}
.segments button{flex:1;padding:3px;min-height:30px;font-size:13px}
.segments button[aria-pressed=true]{color:var(--ui-primary);background:var(--ui-surface);font-weight:600}
.types{max-height:max(360px,calc(100dvh - 405px));overflow:auto;scrollbar-width:thin;padding:4px}
.types>small{display:block;padding:10px}
.types button svg{grid-row:1/3;align-self:center}.emblem{display:grid;place-items:center;border-radius:8px;width:32px;height:32px;background:var(--ui-selected-bg);color:var(--ui-primary)}.emblem svg{width:20px;height:20px}
.types button{text-align:left;display:grid;grid-template-columns:17px minmax(0,1fr);gap:3px 10px;width:100%;padding:10px 12px;overflow-wrap:anywhere}
.types button[aria-current=true]{background:var(--ui-selected-bg);color:var(--ui-selected);font-weight:600}
.types button[aria-current=true] code{color:var(--ui-selected)}
.types button:hover{background:var(--ui-canvas)}
.body{overflow-wrap:anywhere}
.sections{border-bottom:1px solid var(--ui-divider);margin:10px -24px 18px;padding-inline:24px;gap:24px}
.sections button{border-bottom:3px solid transparent;border-radius:0;padding:10px 0;white-space:nowrap}
.sections [aria-pressed=true]{color:var(--ui-primary);border-color:var(--ui-primary);font-weight:600}
.sections .badge{padding:1px 6px;font-size:12px}
.hint,.sample section{padding:14px;border-radius:8px;color:var(--ui-info);background:var(--ui-info-bg);font-size:13px}
.body>.hint{margin-bottom:16px}
.tools{margin-bottom:18px;gap:10px}
.tools input{flex:1;min-width:130px;max-width:240px}
.tools .actions{margin-left:auto;gap:8px}
.table-wrap{margin:0 -24px}
td,th{padding:10px;min-width:60px}
td:first-child,th:first-child{padding-left:24px;min-width:66px;font-weight:400;color:var(--ui-muted)}
td:last-child,th:last-child{text-align:right;padding-right:20px;white-space:nowrap;min-width:106px}
td button{padding-inline:6px}
td{height:58px}
.default{margin-left:5px;padding:1px 4px;border:1px solid var(--ui-divider);border-radius:4px;color:var(--ui-primary);white-space:nowrap}
.state{white-space:nowrap}
.state:before{content:'';display:inline-block;width:7px;height:7px;background:currentColor;border-radius:50%;margin-right:6px}
.on{color:var(--ui-success)}
.pick{display:none;text-align:left;margin-bottom:12px;overflow-wrap:anywhere}
.stack{display:grid;gap:14px;align-content:start;min-width:0}
.box{padding:24px}
article{border-bottom:1px solid var(--ui-divider);padding-block:12px}
summary{color:var(--ui-primary);cursor:pointer}
.sample{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:16px}
.sample section{background:var(--ui-canvas);color:inherit;padding:20px}
.sample input{width:100%}
@media(max-width:1199px){
 .emblem{display:none}.layout{gap:14px}.panel{padding:16px}
 .sections,.table-wrap{margin-inline:-16px}.sections{padding-inline:16px;gap:16px}
 .tools .actions{gap:4px}.tools button{padding-inline:8px}
 td,th{padding-inline:6px}td:first-child,th:first-child{padding-left:16px}
}
@media(max-width:1079px){
 section.library{display:none}.layout{display:block}.pick{display:block}
 .types{max-height:none}.sample{grid-template-columns:1fr}
}
@media(max-width:767px){
 .sections{gap:6px;justify-content:space-between;font-size:13px}.sections .badge{display:none}
 .tools input{max-width:none}.tools .actions{width:100%;justify-content:space-between}
 .table-wrap{margin:0}.body td,.body td:first-child,.body td:last-child{height:auto;min-width:0;text-align:left;padding:4px 0}
 .body tr{display:grid;grid-template-columns:minmax(0,1fr) auto;gap:3px 10px}
 .body td:first-child,.body td:nth-child(4){display:none}
 .body td:nth-child(2){grid-area:1/1}
 .body td:nth-child(3){grid-area:2/1}
 .body td:nth-child(5){grid-area:1/2;align-self:center;text-align:right}
 .body td:last-child{grid-area:2/2;text-align:right}
 .body td:before{display:none}.body footer .actions{gap:5px}
 .body footer button,.body footer select{padding-inline:7px}
 .segments button{min-height:44px}
}
@media(max-width:374px){.sections{font-size:12px;padding-inline:10px}.tools .actions{flex-wrap:wrap}}
</style>
