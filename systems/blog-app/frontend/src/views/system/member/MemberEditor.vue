<script setup lang="ts">
import { ref } from 'vue'
import type { List, Row } from '../../../types/common'
import { addMember, getMember, getEffectivePermissions, listDirectoryUsers, updateMemberRoles, updateMemberStatus } from '../../../api/system/member'
import type { DirectoryUser, EffectivePermissions, Member } from '../../../types/system/member'
import { listAllRoles } from '../../../api/system/role'
import type { Role } from '../../../types/system/role'
import { canWrite, context, hasRole } from '../../../stores/workspace'
import { format } from '../../../utils/system/display'
import EditorDialog, { type Change, type Mode } from '../components/EditorDialog.vue'
import { difference, scopeText } from '../../../utils/system/permission'

const emit = defineEmits<{ saved: []; reload: [] }>()
const dialog = ref<InstanceType<typeof EditorDialog>>()
const person = ref('')
const roles = ref<Role[]>([]), chosen = ref<string[]>([])
const effective = ref<EffectivePermissions>()
const directory = ref<List<DirectoryUser>>({ items: [] })
const previous = (row: Partial<Member>) => row.roles ?? []

function open(row: Row = {}, action: Mode = 'detail') {
  return dialog.value?.open(row, action)
}
defineExpose({ open })

async function people(cursor?: string) {
  try {
    const list = await listDirectoryUsers(cursor)
    directory.value = { items: cursor ? [...directory.value.items, ...list.items] : list.items, nextCursor: list.nextCursor }
  } catch (e) { dialog.value?.fail(e) }
}
async function loadRoles() {
  roles.value = (await listAllRoles()).filter(r => r.roleType !== 'SYSTEM')
}
function reset() {
  roles.value = []
  person.value = ''
  effective.value = undefined
  directory.value = { items: [] }
}
async function load(current: Partial<Member>, mode: Mode) {
  person.value = ''
  effective.value = undefined
  if (mode === 'create') await people()
  if (mode === 'binding') {
    await loadRoles()
    chosen.value = previous(current).map(r => r.id)
  }
  if (mode === 'effective') effective.value = await getEffectivePermissions(String(current.id))
  return current
}
async function reloadConflict(row: Partial<Member>, mode: Mode) {
  const latest = await getMember(String(row.id))
  if (mode === 'binding') await loadRoles()
  return { row: latest }
}
function prepare(row: Partial<Member>, mode: Mode, reason: string): Change {
  if (mode === 'create') {
    const userId = person.value
    return { submit: () => addMember({ reason, userId }), note: '添加中心用户 '+userId }
  }
  const id = String(row.id), version = String(row.version)
  if (mode === 'status') {
    const enabled = row.pendingEnabled ?? !row.enabled
    const note = row.pendingEnabled != null ? '核对中心确认结果，继续完成'+(enabled?'启用':'停用')
      : enabled ? '启用后按当前绑定生效' : '停用后保留角色绑定'
    return {
      submit: () => updateMemberStatus(id, version, { reason, enabled }), note,
      failureMessage: '。请关闭并重新查看成员状态，若仍待确认，请核对后继续。',
    }
  }
  const picked = roles.value.filter(r => chosen.value.includes(r.id))
  const bindings = picked.map(r => ({ id: r.id, version: r.version }))
  return {
    submit: () => updateMemberRoles(id, version, { reason, roles: bindings }),
    note: difference(previous(row).map(r => r.code), picked.map(r => r.code)),
  }
}
</script>

<template>
  <EditorDialog ref="dialog" resource="member" :detail="getMember" @reset="reset" :load="load" :prepare="prepare" :reload-conflict="reloadConflict"
    @saved="emit('saved')" @reload="emit('reload')">
    <template #before="{ current, mode }">
      <div class="actions" v-if="current.id">
        <button type="button" @click="open(current)">基本信息</button>
        <button type="button" v-if="current.pendingEnabled==null&&canWrite('member.grant')" @click="open(current,'binding')">附加角色</button>
        <button type="button" v-if="hasRole('ADMIN')" @click="open(current,'effective')">有效权限</button>
      </div>
      <p v-if="current.id&&current.pendingEnabled!=null" role="status">等待确认{{current.pendingEnabled?'启用':'停用'}}，暂不能调整附加角色。</p>
      <p v-if="mode==='binding'">系统角色　{{current.systemRole?format('systemRole',current.systemRole):'未获授权'}}（认证中心维护，只读）</p>
    </template>
    <template #fields="{ current }">
      <template v-if="hasRole('ADMIN')&&current.systemRole==null"><dt>系统角色</dt><dd>未获授权</dd></template>
    </template>
    <template #default="{ current, mode }">
      <template v-if="mode==='detail'">
        <p v-if="!context?.directory">未开通目录</p>
        <div>
          <h3>附加角色</h3><p v-for="r in previous(current)" :key="r.id">{{r.name}} · {{format('enabled',r.enabled)}}</p>
        </div>
        <div class="actions">
          <button type="button" v-if="canWrite('member.status')" @click="open(current,'status')">{{current.pendingEnabled!=null?'核对并继续'+(current.pendingEnabled?'启用':'停用'):current.enabled?'停用':'启用'}}</button>
        </div>
      </template>
      <template v-if="mode==='effective'&&effective">
        <small>{{effective.visibility}} · {{format('createdAt',effective.computedAt)}}</small>
        <p v-if="!effective.permissions.length">暂无有效权限</p>
        <div v-for="p in effective.permissions" :key="p.permissionCode"><strong>{{p.permissionCode}}</strong>
          <p>合并范围　{{p.scopes.map(scopeText).join('、')}}</p>
          <small v-for="s in p.sources" :key="s.roleCode+scopeText(s.scope)">{{s.roleCode}} · {{scopeText(s.scope)}}　</small>
        </div>
      </template>
      <template v-if="mode==='create'">
        <label>中心用户<select v-model="person" required><option value="">选择用户</option>
          <option v-for="p in directory.items" :key="p.id" :value="p.id" :disabled="p.enrolled">{{p.enrolled?'已建档':'待首登'}} · {{p.displayName}} · {{p.id}}</option>
        </select></label>
        <button v-if="directory.nextCursor" type="button" @click="people(directory.nextCursor)">加载更多</button>
      </template>
      <template v-if="mode==='binding'">
        <label class="inline" v-for="r in roles" :key="r.id">
          <input type="checkbox" v-model="chosen" :value="r.id" :disabled="!r.enabled&&!previous(current).some(p=>p.id===r.id)">
          {{r.name}} · {{r.code}} {{r.enabled?'':'（已停用）'}}
        </label>
      </template>
    </template>
  </EditorDialog>
</template>
