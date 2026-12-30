<script setup lang="ts">
import { computed,nextTick,ref } from 'vue'
import { ApiError } from '../../../api/client'
import { getDictionary, saveDictionary } from '../../../api/system/dictionary'
import { asView, colors, lineage, ordered } from '../../../utils/system/dictionary'
import type { Detail, Entry, DictionaryCommand, Structure, Option, References } from '../../../types/system/dictionary'
import DictTag from '../../../components/dictionary/DictTag.vue'

const titles={
  create:'新建字典',edit:'编辑字典',copy:'复制为业务字典',toggle:'调整字典状态',retire:'删除字典',
  add:'新增字典项',update:'编辑字典项',state:'调整选项状态',remove:'删除字典项',setDefault:'调整默认项',import:'批量导入',
}
type Action=keyof typeof titles
const emit=defineEmits<{saved:[id:string]}>()
const drawer=ref<HTMLDialogElement>(),confirm=ref<HTMLDialogElement>(),problem=ref<HTMLElement>()
const action=ref<Action>('create'),source=ref<Detail>(),entry=ref<Entry>(),refs=ref<References>()
const typeForm=ref({name:'',code:'',structure:'FLAT' as Structure,description:''})
const blank=():Option=>({value:'',label:'',parent:null,sort:10,color:'blue',enabled:true,remark:''})
const option=ref(blank()),makeDefault=ref(false),payload=ref(''),reason=ref('')
const error=ref(''),stale=ref(''),saving=ref(false),blocked=ref(false),summary=ref('')
const head=computed(()=>source.value?.head)
const isType=computed(()=>['create','edit','copy'].includes(action.value))
const isItem=computed(()=>['add','update'].includes(action.value))
const destructive=computed(()=>['retire','remove'].includes(action.value) ||
  (action.value==='toggle'&&head.value?.enabled)||(action.value==='state'&&entry.value?.option.enabled))
const parents=computed(()=>{
  if(!source.value) return []
  const {items,defaultValue}=asView(source.value)
  const list=ordered(items)
  return list.filter(o=>{
    if(o.value===entry.value?.option.parent) return true
    const path=lineage(list,o)
    return o.enabled&&path.length<3&&!path.some(x=>x.value===entry.value?.option.value)
      && !refs.value?.counts.some(x=>x.value===o.value&&x.count)
      && o.value!==defaultValue
  }).map(o=>({value:o.value,label:lineage(list,o).map(x=>x.label).join(' / ')}))
})
const leaf=computed(()=>!entry.value||!source.value?.items.some(e=>e.option.parent===entry.value?.option.value))
const count=computed(()=>refs.value?.counts.find(c=>c.value===entry.value?.option.value)?.count)
const impact=computed(()=>{
  if(!source.value)return ''
  if(action.value==='copy')return '将复制选项和层级，重新分配标识，不复制绑定与历史。'
  const total=refs.value?.available?refs.value.total:null
  const text=total==null?'引用数暂时无法核验':'关联 '+refs.value?.bindings+' 个字段，涉及 '+total+' 条业务记录'
  if(action.value==='remove'||action.value==='retire')return text+'。删除后无法恢复，编码或字典值不可复用。'
  if(destructive.value)return text+'。停用后不能新增选择，历史记录保留。停用节点会清除子树内的默认项。'
  return text+'。标签变更将同步影响历史回显。'
})
async function open(mode:Action,detail?:Detail,item?:Entry,references?:References,parent?:string){
  action.value=mode;source.value=detail;entry.value=item;refs.value=references
  error.value='';stale.value='';blocked.value=false;reason.value='';payload.value=''
  const h=detail?.head
  typeForm.value={name:mode==='copy'?'':h?.name??'',code:mode==='copy'?'':h?.code??'',
    structure:h?.structure??'FLAT',description:h?.description??''}
  option.value=item?{...item.option}:{...blank(),parent:parent??null,
    sort:Math.min(9999,Math.max(0,...(detail?.items.map(e=>e.option.sort)??[]))+10)}
  makeDefault.value=!!item&&h?.defaultItemId===item.id
  if(mode==='state'){
    option.value.enabled=!item!.option.enabled
    if(!option.value.enabled)makeDefault.value=false
  }
  if(mode==='setDefault')makeDefault.value=!makeDefault.value
  await nextTick()
  drawer.value?.showModal()
  drawer.value?.querySelector<HTMLElement>('input:not([readonly]),textarea')?.focus()
}
defineExpose({open})

let command: DictionaryCommand
const showError=async (text:string)=>{
  error.value=text;await nextTick();problem.value?.focus()
}
function fieldText(o:Option) {
  return [o.label+'（'+o.value+'）',o.enabled?'启用':'停用',colors[o.color], '排序 '+o.sort,
    '上级 '+(o.parent||'无'),o.remark||''].filter(Boolean).join(' · ')
}
function prepare(){
  if(saving.value||blocked.value)return
  error.value=''
  const mode=action.value,h=head.value,o=option.value,e=entry.value
  if(!reason.value.trim()) return showError('请填写变更原因')
  let text=''
  if(mode==='create'||mode==='edit'||mode==='copy'){
    const {name,code,structure,description}=typeForm.value
    if(!name.trim())return showError('请输入字典名称')
    if(mode!=='edit'&&(!/^[a-z][a-z0-9_]*([.][a-z][a-z0-9_]*)*$/.test(code)||/^system([.]|$)/.test(code)))
      return showError('编码应以小写字母开头，按点分段，不能使用 system 保留前缀')
    if (mode === 'edit') command = { mode, head: h!, data: { name, description, enabled: h!.enabled } }
    else if (mode === 'copy') command = { mode, head: h!, data: { name, description, code } }
    else command = { mode, data: { name, description, code, structure } }
    text=(h?'原字典　'+h.name+' · '+h.code+'\n':'')+'保存为　'+name+' · '+code+' · '+(structure==='TREE'?'树形':'平级')+'\n说明　'+description
  }else if(mode==='retire'){
    command = { mode, head: h! }
    text='删除字典　'+h!.name
  }else if(mode==='toggle'){
    command = { mode, head: h!, data: { name: h!.name, description: h!.description, enabled: !h!.enabled } }
    text=h!.name+(h!.enabled?'　启用 → 停用':'　停用 → 启用')
  }else if(mode==='import'){
    let items:unknown
    try {items=JSON.parse(payload.value)} catch {return showError('JSON 语法错误，请检查引号和括号')}
    if(!Array.isArray(items)||!items.length||items.length>100)return showError('每次导入 1–100 个选项')
    if(items.length+source.value!.items.length>500)return showError('导入后不能超过 500 项')
    const values=new Set(source.value!.items.map(x=>x.option.value))
    for(const [index,row] of items.entries()){
      if(!row||typeof row.value!=='string'||typeof row.label!=='string'||!row.label.trim()||values.has(row.value))
        return showError('第 '+(index+1)+' 项标签或值无效，或值重复')
      values.add(row.value)
    }
    command = { mode, head: h!, data: { items } }
    text='仅追加 '+items.length+' 项，整批提交\n'+items.map(x=>x.label+'（'+x.value+'）'+(x.parent?' ← '+x.parent:'')).join('\n')
  }else{
    if(mode==='remove'){
      command = { mode, head: h!, itemId: e!.id }
      text='删除字典项　'+fieldText(o)
    }else{
      if(!o.label.trim()||!/^[A-Za-z0-9][A-Za-z0-9_.-]{0,63}$/.test(o.value))return showError('请检查标签和字典值格式')
      if(source.value!.items.some(x=>x.id!==e?.id&&(x.option.value===o.value||
          x.option.parent===o.parent&&x.option.label===o.label.trim())))return showError('字典值或同级标签重复')
      const data = { option: o, makeDefault: makeDefault.value }
      command = mode === 'add' ? { mode, head: h!, data } : { mode, head: h!, itemId: e!.id, data }
      text=(e?'原选项　'+fieldText(e.option)+'\n':'')+'新选项　'+fieldText(o)
      const old=source.value!.items.find(x=>x.id===h!.defaultItemId)
      if(makeDefault.value||old&&old.id===e?.id)
        text+='\n默认　'+(old?.option.label??'无')+' → '+(makeDefault.value?o.label:'无')
    }
  }
  summary.value=text
  confirm.value?.showModal()
}
async function save(){
  if(saving.value||!reason.value.trim())return
  saving.value=true
  try{
    const res=await saveDictionary(command, reason.value.trim())
    confirm.value?.close();drawer.value?.close()
    emit('saved',action.value==='retire'?'':res.id)
  }catch(e){
    confirm.value?.close()
    if(e instanceof ApiError&&e.status===412&&head.value){
      const previous=head.value
      try{
        const latest=await getDictionary(previous.id)
        const current=latest.items.find(x=>x.id===entry.value?.id)
        blocked.value=!!entry.value&&!current
        stale.value='版本已从 '+previous.version+' 变为 '+latest.head.version+'，请核对最新内容并重新确认。'+
          (blocked.value?'该项已删除，请关闭并刷新。':current?fieldText(current.option):latest.head.name+' · '+(latest.head.description||''))
        source.value=latest;entry.value=current
        if(current&&!isItem.value) {
          option.value={...current.option}
          makeDefault.value=latest.head.defaultItemId===current.id
          if(action.value==='state'){option.value.enabled=!current.option.enabled;if(!option.value.enabled)makeDefault.value=false}
          if(action.value==='setDefault')makeDefault.value=!makeDefault.value
        }
      }catch{blocked.value=true;stale.value='无法读取最新版本，请刷新后再操作。'}
    }
    await showError(e instanceof Error?e.message:'保存结果不明，请核实后再操作')
  }finally{saving.value=false}
}
async function fileSelected(e:Event) {
  const file=(e.target as HTMLInputElement).files?.[0]
  if(!file)return
  if(file.size>100000)return showError('请选择小于 100 KB 的 JSON 文件')
  try{payload.value=await file.text()}catch{await showError('文件读取失败')}
}
</script>

<template>
  <dialog ref="drawer" aria-labelledby="dict-heading" @cancel="saving&&$event.preventDefault()">
    <form @submit.prevent="prepare">
      <div class="actions"><h2 id="dict-heading">{{titles[action]}}</h2>
        <button type="button" class="text" @click="drawer?.close()" :disabled="saving">关闭</button></div>
      <p v-if="error" ref="problem" role="alert" tabindex="-1">{{error}}</p>
      <p v-if="stale" class="preview">{{stale}}</p>
      <p v-if="head">{{head.name}} · {{head.code}} · v{{head.version}}</p>
      <template v-if="isType">
        <label>字典名称<input v-model.trim="typeForm.name" maxlength="32" required></label>
        <label>字典编码<input v-model.trim="typeForm.code" maxlength="64" placeholder="customer.level" required :readonly="action==='edit'">
          <small>小写字母开头，可用数字、点及下划线。创建后不可修改。</small></label>
        <label>字典结构<select v-model="typeForm.structure" :disabled="action!=='create'"><option value="FLAT">平级列表</option><option value="TREE">树形分类 · 最多三级</option></select></label>
        <label>说明<textarea v-model.trim="typeForm.description" maxlength="160"/></label>
      </template>
      <template v-else-if="action==='import'">
        <p>仅追加，不覆盖已有选项。每批最多 100 项，不导入默认设置和引用。</p>
        <label>选择 JSON 文件<input type="file" accept=".json,application/json" @change="fileSelected"></label>
        <label>或粘贴 JSON 数组<textarea v-model="payload" required rows="10" maxlength="100000" placeholder='[{"value":"01","label":"一级"}]'/></label>
        <small>value 必须是字符串。树形选项的 parent 填写上级字典值。可用颜色为 blue、red、green、amber、gray、violet。</small>
      </template>
      <template v-else-if="isItem">
        <label>显示标签<input v-model.trim="option.label" required maxlength="32"></label>
        <label>字典值<input v-model.trim="option.value" required maxlength="64" :readonly="!!entry">
          <small>区分大小写，创建后不可修改。首位须为字母或数字。</small></label>
        <label v-if="head?.structure==='TREE'">上级分类<select v-model="option.parent">
          <option :value="null">顶层</option><option v-for="o in parents" :key="o.value" :value="o.value">{{o.label}}</option>
        </select></label>
        <label>排序<input v-model.number="option.sort" type="number" min="0" max="9999" required></label>
        <label>标签颜色<select v-model="option.color"><option v-for="(name,key) in colors" :value="key" :key="key">{{name}}</option></select></label>
        <div>显示效果　<DictTag :option="{...option,label:option.label||'标签预览'}"/></div>
        <label class="inline"><input v-model="makeDefault" type="checkbox" :disabled="!leaf||!option.enabled||!head?.enabled">设为默认项（替换原默认）</label>
        <label>备注<textarea v-model.trim="option.remark" maxlength="160"/></label>
      </template>
      <p v-else-if="entry"><DictTag :option="entry.option"/>　{{entry.option.value}} · {{count??'—'}} 条记录</p>
      <p v-if="impact" class="preview">{{impact}}</p>
      <label>变更原因<textarea v-model.trim="reason" required maxlength="200" placeholder="说明调整原因"/></label>
      <div class="actions">
        <button type="button" :disabled="saving" @click="drawer?.close()">取消</button>
        <button class="primary" :disabled="saving||blocked||!reason.trim()">下一步</button>
      </div>
    </form>
  </dialog>
  <dialog ref="confirm" class="confirm" aria-labelledby="dict-confirm" @cancel="saving&&$event.preventDefault()">
    <form @submit.prevent="save">
      <h2 id="dict-confirm">确认{{titles[action]}}</h2><div class="preview">{{summary}}</div>
      <p>{{impact}}</p><p>原因　{{reason}}</p>
      <div class="actions"><button type="button" :disabled="saving" @click="confirm?.close()">返回修改</button>
        <button :class="destructive?'danger':'primary'" :disabled="saving">{{saving?'提交中…':'确认保存'}}</button></div>
    </form>
  </dialog>
</template>
