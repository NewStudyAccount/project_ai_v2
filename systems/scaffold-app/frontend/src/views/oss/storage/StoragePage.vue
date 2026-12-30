<script setup lang="ts">
import { computed, onMounted, reactive, ref, shallowRef } from 'vue'
import { ElDropdown, ElDropdownItem, ElDropdownMenu, ElSkeleton } from 'element-plus'
import { hasPermission, hasRole } from '../../../stores/workspace'
import { useList } from '../../../api/oss/common'
import { conflict, message } from '../../../utils/oss/error'
import { defaultStorage, refreshStorageOptions } from '../../../stores/oss/storage'
import type { Detail } from '../../../types/oss/common'
import { createStorage, deleteStorage, getStorage, listStorages, setDefaultStorage, testConnection, updateStorage, updateStorageStatus } from '../../../api/oss/storage'
import type { Location, Storage } from '../../../types/oss/storage'
import Overlay from '../components/Overlay.vue'
import Pager from '../components/Pager.vue'

const {result,busy,page,load,hasNext,error,notice}=useList(listStorages)
const editable=computed(()=>hasRole('ADMIN') && hasPermission('oss.storage.write'))
const q=ref(''),enabled=ref('')
const titles={add:'新增存储',edit:'编辑存储',detail:'存储详情',test:'连接测试',status:'调整启用状态',remove:'删除存储配置',change:'切换默认存储'}
type Action=keyof typeof titles
const action=ref<Action>(),current=shallowRef<Detail<Storage>>()
const working=ref(false),opening=ref(false),failure=ref(''),tested=ref(''),reason=ref(''),stale=ref(false)
const accessKeyId=ref(''),secretAccessKey=ref(''),replaceKeys=ref(false),ack=ref(false)
const empty=():Location=>({name:'',endpoint:'',region:'',bucket:'',addressStyle:'PATH',publicUrl:''})
const model=reactive(empty())
const locationChanged=computed(()=>current.value && (['endpoint','region','bucket','addressStyle'] as const).some(k=>current.value?.[k]!==model[k]))
const needKeys=computed(()=>!current.value || replaceKeys.value || locationChanged.value)
const changedUrl=computed(()=>current.value?.locationLocked && model.publicUrl.replace(/\/+$/,'')!==current.value.publicUrl)
const blocked=computed(()=>{
  const s=current.value
  if(!s)return ''
  if(s.isDefault && (action.value==='status'||action.value==='remove'))return '请先将其他已启用的存储设为默认。'
  if(action.value==='remove' && s.locationLocked)return '存在关联文件或未清除对象，当前不能删除。'
  if(action.value==='change' && (!s.enabled||s.isDefault||!defaultStorage.value))return '当前配置无法设为默认，请刷新列表。'
  return ''
})
function search(reset=false){
  if(reset){q.value='';enabled.value=''}
  void load({q:q.value.trim(),enabled:enabled.value === '' ? undefined : enabled.value === 'true'})
}
async function reload(){
  await load({q:q.value.trim(),enabled:enabled.value === '' ? undefined : enabled.value === 'true'})
  try { await refreshStorageOptions() } catch(e){ error.value=message(e) }
}
onMounted(reload)
function clearKeys(){accessKeyId.value='';secretAccessKey.value=''}
function close(){
  clearKeys()
  action.value=undefined
  current.value=undefined
  if(stale.value)void reload()
}
async function open(op:Action,item?:Storage){
  if(opening.value||working.value)return
  opening.value=true
  failure.value=''; notice.value='';tested.value='';reason.value='';ack.value=false
  stale.value=false;replaceKeys.value=false;clearKeys()
  try {
    if(op==='change')await refreshStorageOptions()
    const s=item?await getStorage(item.id):undefined
    current.value=s
    Object.assign(model,empty())
    if(s)Object.assign(model,{name:s.name,bucket:s.bucket,region:s.region,endpoint:s.endpoint,addressStyle:s.addressStyle,publicUrl:s.publicUrl})
    action.value=op
  } catch(e){error.value=message(e)}
  finally{opening.value=false}
}
const testing=ref(false)
async function submit(testDraft=false){
  const op=action.value,s=current.value
  if(!op || working.value || blocked.value || stale.value)return
  const why=reason.value.trim()
  if(!why){failure.value='请填写操作原因';return}
  failure.value=''; tested.value=''
  const edit=op==='edit'||op==='add'
  if(edit && needKeys.value && (!accessKeyId.value.trim()||!secretAccessKey.value.trim())){
    failure.value='请填写完整的访问凭据';return
  }
  if(edit && changedUrl.value && !ack.value && !testDraft){failure.value='请确认公共链接变更影响';return}
  const test=testDraft||op==='test'
  working.value=true;testing.value=test
  try {
    if (edit) {
      const credentials = { accessKeyId: accessKeyId.value, secretAccessKey: secretAccessKey.value }
      if (s) {
        const body = { reason: why, ...model, ...(needKeys.value ? { credentials } : {}) }
        if (test) await testConnection(s, body)
        else await updateStorage(s, body)
      } else {
        const body = { reason: why, ...model, credentials }
        if (test) await testConnection(undefined, body)
        else await createStorage(body)
      }
    } else if (s) {
      if (test) await testConnection(s, { reason: why })
      else if (op==='status') await updateStorageStatus(s, { enabled: !s.enabled, reason: why })
      else if (op==='change') await setDefaultStorage(s, { currentDefaultId: defaultStorage.value!.id, reason: why })
      else if (op==='remove') await deleteStorage(s, why)
    }
    if(test){ tested.value='已验证对象写入、读取和删除。配置未修改。';return }
    notice.value=op==='change'?'默认存储已切换，历史文件仍在原存储。':op==='remove'?'已删除配置，远端桶保留。':'存储配置已更新。'
    close()
    if(op==='add'){q.value='';enabled.value=''}
    await reload()
  }catch(e){
    failure.value=message(e)
    stale.value=conflict(e)
    if(stale.value)failure.value+=' 请关闭并重新核对配置。'
    clearKeys()
  }finally{working.value=false;testing.value=false}
}
</script>

<template>
  <section class="oss screen">
    <div class="crumb">对象存储　›　存储配置</div>
    <div class="heading"><h1>存储配置</h1>
      <button v-if="editable" class="primary" :disabled="opening" @click="open('add')">＋ 新增存储</button>
    </div>
    <form class="filters panel" @submit.prevent="search()">
      <label>存储名称或 Bucket<input v-model="q" type="search" maxlength="255" placeholder="搜索名称或 Bucket"></label>
      <label>启用状态<select v-model="enabled"><option value="">全部状态</option><option value="true">已启用</option><option value="false">已停用</option></select></label>
      <div class="actions"><button :disabled="busy">查询</button><button type="button" @click="search(true)">重置</button></div>
    </form>
    <div v-if="error" role="alert">{{error}} <button @click="reload">刷新</button></div>
    <div v-if="notice" role="status">{{notice}}</div>
    <div class="panel list" :aria-busy="busy">
      <div class="bar">
        <strong>存储列表 <span class="badge">{{result?.total??0}}</span></strong>
        <small>{{busy?'更新中…':'新文件写入默认存储，历史文件保留在原存储'}}</small>
      </div>
      <ElSkeleton v-if="!result && busy" :rows="5" :throttle="200"/>
      <template v-if="result">
        <div v-if="!result.items.length" class="empty">
          {{q||enabled?'没有符合条件的存储':'尚未配置存储，请新增第一项作为默认存储。'}}
          <button v-if="q||enabled" class="text" @click="search(true)">清空筛选</button>
        </div>
        <div v-else class="table-wrap">
          <table aria-label="存储配置"><thead><tr><th>存储名称</th><th>Bucket</th><th class="secondary">公共访问地址</th><th class="num">文件数</th><th>状态</th><th>操作</th></tr></thead>
            <tbody><tr v-for="s in result.items" :key="s.id">
              <td><div class="object">
                <span class="symbol"><svg viewBox="0 0 24 24"><path d="M3 6a9 3.5 0 1 0 18 0 9 3.5 0 1 0-18 0M3 6v12a9 3.5 0 0 0 18 0V6M3 12a9 3.5 0 0 0 18 0"/></svg></span>
                <div><button class="name" @click="open('detail',s)">{{s.name}}</button><span v-if="s.isDefault" class="badge selected">默认存储</span></div>
              </div></td>
              <td data-label="Bucket">{{s.bucket}}</td><td class="secondary" data-label="公共访问地址">{{s.publicUrl}}</td>
              <td data-label="文件数" class="num"><RouterLink :to="{path:'/oss/files',query:{storageId:s.id}}">{{s.fileCount}}</RouterLink></td>
              <td><span class="badge" :class="{positive:s.enabled}">{{s.enabled?'已启用':'已停用'}}</span></td>
              <td><div v-if="editable" class="actions ops">
                <button class="text" @click="open('edit',s)">编辑</button>
                <button v-if="!s.isDefault" class="text" @click="open(s.enabled?'change':'status',s)">{{s.enabled?'设为默认':'启用'}}</button>
                <ElDropdown trigger="click">
                  <button class="text" :aria-label="s.name+' 更多操作'">•••</button>
                  <template #dropdown><ElDropdownMenu>
                    <ElDropdownItem @click="open('detail',s)">配置详情</ElDropdownItem>
                    <ElDropdownItem @click="open('test',s)">连接测试</ElDropdownItem>
                    <ElDropdownItem @click="open('status',s)">{{s.enabled?'停用':'启用'}}</ElDropdownItem>
                    <ElDropdownItem divided @click="open('remove',s)">删除配置</ElDropdownItem>
                  </ElDropdownMenu></template>
                </ElDropdown>
              </div><button v-else class="text" @click="open('detail',s)">详情</button></td>
            </tr></tbody>
          </table>
        </div>
        <Pager :total="result.total" :page="page" :next="hasNext" :busy="busy" @change="load"/>
      </template>
    </div>

    <Overlay v-if="action" :key="action" :title="titles[action]" :busy="working" @close="close"
      :mode="action==='detail'?'drawer':action==='edit'||action==='add'?'wide':'confirm'">
      <div v-if="action==='detail' && current" class="inside">
        <h2>{{current.name}} <span v-if="current.isDefault" class="badge selected">默认</span></h2>
        <dl>
          <dt>状态</dt><dd>{{current.enabled?'已启用':'已停用'}}</dd><dt>协议</dt><dd>AWS S3 兼容协议</dd>
          <dt>Bucket</dt><dd>{{current.bucket}}</dd><dt>Region</dt><dd>{{current.region}}</dd>
          <dt>Endpoint</dt><dd>{{current.endpoint}}</dd><dt>寻址方式</dt><dd>{{current.addressStyle==='PATH'?'路径式':'虚拟主机式'}}</dd>
          <dt>公共地址</dt><dd>{{current.publicUrl}}</dd><dt>访问权限</dt><dd>公共读，授权写</dd>
          <dt>访问凭据</dt><dd>已配置 · ••••••••</dd>
          <dt>关联文件</dt><dd><RouterLink :to="{path:'/oss/files',query:{storageId:current.id}}">查看 {{current.fileCount}} 个文件</RouterLink></dd>
        </dl>
        <p class="info">停用后禁止新上传，历史文件的公共链接仍可访问。</p>
        <footer v-if="editable"><button @click="open('test',current)">连接测试</button><button class="primary" @click="open('edit',current)">编辑配置</button></footer>
      </div>
      <form v-else @submit.prevent="submit()" @input="tested='';failure=''">
        <template v-if="action==='edit'||action==='add'">
          <p class="info">使用已建好的 S3 兼容桶和专属凭据，允许匿名读取指定对象，禁止匿名写入和列举。</p>
          <fieldset :disabled="working">
            <label>存储名称<input v-model.trim="model.name" required maxlength="36" placeholder="如 华东图片存储"></label>
            <div class="cols">
              <label>Bucket<input v-model.trim="model.bucket" :disabled="current?.locationLocked" required minlength="3" maxlength="63" placeholder="scaffold-images"></label>
              <label>Region<input v-model.trim="model.region" :disabled="current?.locationLocked" required maxlength="64" placeholder="us-east-1"></label>
            </div>
            <label>服务地址 Endpoint<input v-model.trim="model.endpoint" type="url" :disabled="current?.locationLocked" required maxlength="512" placeholder="http://s3.example.com"></label>
            <label>寻址方式<select v-model="model.addressStyle" :disabled="current?.locationLocked">
              <option value="PATH">路径式（Endpoint / Bucket）</option><option value="VIRTUAL_HOST">虚拟主机式（Bucket.Endpoint）</option>
            </select></label>
            <small v-if="current?.locationLocked">此配置仍有关联对象，存储位置已锁定。切换服务请新增配置。</small>
            <label>公共访问地址<input v-model.trim="model.publicUrl" @input="ack=false" required type="url" maxlength="512" placeholder="含必要桶路径的完整前缀"></label>
            <small v-if="model.publicUrl">{{model.publicUrl.replace(/\/+$/,'')}}/2026/12/29/example.png</small>
            <label v-if="changedUrl" class="inline warn"><input type="checkbox" v-model="ack">确认更改 {{current?.fileCount}} 个文件的公共前缀，旧链接可能失效。</label>
            <label v-if="current&&!locationChanged" class="inline"><input type="checkbox" v-model="replaceKeys" @change="clearKeys">更换访问凭据（不勾选保留原值）</label>
            <div v-if="needKeys" class="cols">
              <label>Access Key ID<input v-model.trim="accessKeyId" required maxlength="256" autocomplete="off"></label>
              <label>Secret Access Key<input v-model="secretAccessKey" type="password" required maxlength="512" autocomplete="new-password"></label>
            </div>
            <small v-if="action==='add'">{{defaultStorage?'保存后自动启用，可在列表中设为默认。':'首项保存后自动启用并设为默认。'}}</small>
          </fieldset>
        </template>
        <template v-else-if="current">
          <p v-if="blocked" class="warn">{{blocked}}</p>
          <template v-else-if="action==='change'">
            <dl><dt>当前默认</dt><dd>{{defaultStorage?.name}}</dd><dt>新默认</dt><dd>{{current.name}}</dd></dl>
            <p class="info">后续上传写入 {{current.bucket}}，既有文件不迁移，历史链接保持不变。</p>
          </template>
          <p v-else-if="action==='remove'">确定移除「{{current.name}}」？只删除配置，保留远端桶。</p>
          <p v-else-if="action==='test'">验证「{{current.name}}」的对象写入、读取和删除，探测文件将在测试后清除。</p>
          <p v-else>确定{{current.enabled?'停用':'启用'}}「{{current.name}}」？已有 {{current.fileCount}} 个文件的链接不受影响。</p>
        </template>
        <label v-if="!blocked">操作原因<input v-model="reason" :disabled="working" required maxlength="200" placeholder="请填写本次操作原因"></label>
        <div v-if="failure" role="alert">{{failure}}</div><div v-if="tested" role="status">{{tested}}</div>
        <footer>
          <button v-if="action==='edit'||action==='add'" type="button" :disabled="working||stale" @click="submit(true)">{{testing?'测试中…':'连接测试'}}</button>
          <div class="actions">
            <button type="button" :disabled="working" :autofocus="action==='remove'||action==='status'" @click="close">{{blocked?'知道了':'取消'}}</button>
            <button v-if="!blocked" :disabled="working||stale" :class="action==='remove'||action==='status'&&current?.enabled?'danger':'primary'">
              {{working?'处理中…':action==='remove'?'确认删除':action==='change'?'确认切换':action==='test'?'开始测试':action==='status'?(current?.enabled?'确认停用':'确认启用'):'保存配置'}}
            </button>
          </div>
        </footer>
      </form>
    </Overlay>
  </section>
</template>
