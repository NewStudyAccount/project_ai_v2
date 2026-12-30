<script setup lang="ts">
import { ref } from 'vue'
import { createRole, deleteRole, getRole, updateRole, updateRoleRules } from '../../../api/system/role'
import type { Rule, RoleDetail } from '../../../types/system/role'
import { canWrite } from '../../../stores/workspace'
import { flatten } from '../../../utils/system/menu'
import type { Node } from '../../../types/system/menu'
import EditorDialog, { type Change, type Mode } from '../components/EditorDialog.vue'
import { difference, scopeText } from '../../../utils/system/permission'
import GrantTree from './GrantTree.vue'

const emit = defineEmits<{ saved: [] }>()
const dialog = ref<InstanceType<typeof EditorDialog>>()
const name = ref(''), code = ref(''), description = ref('')
const rules = ref<Rule[]>([])
const ruleNames = (list: Rule[]) => list.map(r => r.permissionCode+' ['+scopeText(r)+']')

function open(row: Partial<RoleDetail> = {}, action: Mode = 'detail') {
  return dialog.value?.open(row, action)
}
defineExpose({ open })
function locked(row: Partial<RoleDetail>, mode: Mode) {
  return mode==='rules' && (!canWrite('role.grant') || row.roleType!=='CUSTOM' && row.code!=='DEFAULT')
}
async function load(current: Partial<RoleDetail>, mode: Mode) {
  name.value = mode==='copy' ? '' : String(current.name ?? '')
  code.value = mode==='copy' ? '' : String(current.code ?? '')
  description.value = String(current.description ?? '')
  if (mode === 'rules') {
    for (const node of flatten(current.tree as Node[])) {
      if (!node.id && node.treeKey) node.id = node.treeKey
      if (!node.pageId && node.pageKey) node.pageId = node.pageKey
    }
  }
  rules.value = JSON.parse(JSON.stringify(current.rules ?? []))
  return current
}
function prepare(row: Partial<RoleDetail>, mode: Mode, reason: string): Change {
  const id = String(row.id), version = String(row.version)
  if (mode === 'status') {
    const enabled = !row.enabled
    return { submit: () => updateRole(id, version, { reason, enabled }),
      note: enabled ? '启用后按当前绑定生效' : '停用影响 '+row.memberCount+' 名成员' }
  }
  if (mode === 'delete') return { submit: () => deleteRole(id, version, { reason }), note: '仅可删除已停用、无绑定且无规则的角色' }
  if (mode === 'rules') {
    const payload = { reason, rules: rules.value }
    return {
      submit: () => updateRoleRules(id, version, payload),
      note: (row.code==='DEFAULT'?'影响所有初始角色成员。':'')+difference(ruleNames(row.rules!),ruleNames(rules.value)),
    }
  }
  const payload = { reason, name: name.value, description: description.value }
  const create = mode === 'create' || mode === 'copy'
  const newRole = {
    ...payload, code: code.value,
    ...(mode === 'copy' ? { sourceId: id, sourceVersion: version } : {}),
  }
  return {
    submit: () => create ? createRole(newRole) : updateRole(id, version, payload),
    note: (mode==='copy'?'创建停用副本，不复制成员。\n':'')+code.value+' · '+name.value,
  }
}
</script>

<template>
  <EditorDialog ref="dialog" resource="role" :detail="getRole" @reset="rules=[]" :load="load" :prepare="prepare" :locked="locked" @saved="emit('saved')">
    <template #default="{ current, mode }">
      <p v-if="mode==='rules'&&current.code==='DEFAULT'">首页、个人信息始终保留。调整规则会影响所有使用初始角色的成员。</p>
      <p v-if="mode==='rules'&&current.code==='ADMIN'">自动拥有当前系统全部已启用权限及全部数据范围。</p>
      <div class="actions" v-if="mode==='detail'&&current.roleType==='CUSTOM'&&canWrite('role.write')">
        <button type="button" @click="open(current,'edit')">编辑</button>
        <button type="button" @click="open(current,'copy')">复制</button>
        <button type="button" class="remove" @click="open(current,'delete')">删除</button>
        <button type="button" @click="open(current,'status')">{{current.enabled?'停用':'启用'}}</button>
      </div>
      <template v-if="['edit','copy','create'].includes(mode)">
        <label>角色名称<input v-model.trim="name" maxlength="80" required></label>
        <label>角色代码<input v-model.trim="code" :disabled="mode==='edit'" pattern="[a-zA-Z][a-zA-Z0-9_\-]{0,63}" required></label>
        <label>说明<textarea v-model="description" maxlength="255"></textarea></label>
      </template>
      <GrantTree v-if="mode==='rules'&&current.tree" :nodes="current.tree as Node[]" v-model="rules" :readonly="locked(current,mode)" />
    </template>
  </EditorDialog>
</template>
