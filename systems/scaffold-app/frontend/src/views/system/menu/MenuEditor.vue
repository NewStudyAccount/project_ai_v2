<script setup lang="ts">
import { ref } from 'vue'
import { fields, attributes, lookup } from '../../../stores/system/dictionary'
import { createMenu, deleteMenu, listMenus, updateMenu } from '../../../api/system/menu'
import type { Node, Registered } from '../../../types/system/menu'
import { listPermissions } from '../../../api/system/permission'
import { canWrite, hasPermission } from '../../../stores/workspace'
import { flatten } from '../../../utils/system/menu'
import { format, labels } from '../../../utils/system/display'
import EditorDialog, { type Change, type Mode } from '../components/EditorDialog.vue'
import MenuForm from './MenuForm.vue'

const props = defineProps<{ nodes: Node[]; pages: Registered[]; version: string }>()
const emit = defineEmits<{ saved: []; reload: []; role: [id: string] }>()
const dialog = ref<InstanceType<typeof EditorDialog>>()
const menu = ref<InstanceType<typeof MenuForm>>()
let menuVersion = ''

function open(row: Partial<Node> = {}, action: Mode = 'detail') {
  menuVersion = props.version
  return dialog.value?.open(row, action)
}
defineExpose({ open })
async function load(row: Partial<Node>, mode: Mode) {
  if (row.nodeType==='BUTTON' && mode==='detail' && hasPermission('sys.permission.read')) {
    const data = await listPermissions({ code: String(row.permissionCode) })
    return { ...row, interfaces: data.items.find(p=>p.code===row.permissionCode)?.interfaces ?? [] }
  }
  return row
}
function prepare(row: Partial<Node>, mode: Mode, reason: string): Change {
  const id = String(row.id), version = menuVersion
  if (mode === 'delete') {
    return { submit: () => deleteMenu(id, version, { reason }), note: row.adminOnly ? '移除按钮后管理员固定权限仍保留' : '删除前将检查引用' }
  }
  if (!menu.value || menu.value.missing) throw new Error('暂无可用页面')
  const payload = menu.value.data()
  let note = Object.entries(payload).map(([k,v]) =>
    (labels[k]||k)+'　'+(k===attributes.menu ? lookup(fields.menu,v)?.label ?? String(v) : format(k,v))).join('\n')
  if ('permissionCode' in payload && payload.permissionCode) {
    const page = flatten(props.nodes).find(p=>p.id===payload.pageId)
    note += '\n所属页面　'+page?.name
    if (['sys.member.add','sys.member.status','sys.member.grant','sys.role.write','sys.role.grant','sys.menu.write','sys.dictionary.write'].includes(String(payload.permissionCode)))
      note += '\n恢复内置节点，管理员专用限制不变'
  }
  if ('nodeType' in payload) return { submit: () => createMenu(version, { reason, ...payload }), note }
  return { submit: () => updateMenu(id, version, { reason, ...payload }), note }
}
async function reloadConflict(row: Partial<Node>) {
  const latest = await listMenus()
  const changed = flatten(latest.items).find(n=>n.id===row.id)
  emit('reload')
  if (row.id && !changed) return { stale: '', removed: '该菜单已移除，请关闭后重新读取' }
  menuVersion = latest.version
  return { stale: changed ? '最新菜单　'+changed.name+' · 排序 '+changed.sortNo+' · '+format('visible',changed.visible) : '菜单已更新，请核对所属页面和上级目录' }
}
</script>

<template>
  <EditorDialog ref="dialog" resource="menu" :load="load" :prepare="prepare" :disabled="menu?.missing"
    :reload-conflict="reloadConflict" @saved="emit('saved')">
    <template #default="{ current, mode }">
      <MenuForm ref="menu" v-if="['create','edit'].includes(mode)" :nodes="nodes" :pages="pages"
        :existing="current.id ? current as unknown as Node : undefined" />
    </template>
    <template #conflicts="{ conflicts }">
      <div v-for="c in conflicts" :key="c.id">{{c.name}} · {{format('enabled',c.enabled)}}
        <button v-if="c.roleType==='CUSTOM'&&canWrite('role.grant')" type="button" @click="emit('role',c.id)">配置权限</button>
      </div>
    </template>
  </EditorDialog>
</template>
