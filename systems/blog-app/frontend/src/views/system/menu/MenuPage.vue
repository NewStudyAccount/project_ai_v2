<script setup lang="ts">
import { computed, ref } from 'vue'
import { useRouter } from 'vue-router'
import { listMenus } from '../../../api/system/menu'
import type { MenuList, Node, Registered } from '../../../types/system/menu'
import type { StandardPage } from '../../../router/pages'
import { canWrite } from '../../../stores/workspace'
import { flatten } from '../../../utils/system/menu'
import { format } from '../../../utils/system/display'
import SystemList from '../components/SystemList.vue'
import type { List, Row } from '../../../types/common'
import MenuEditor from './MenuEditor.vue'

defineProps<{ page: StandardPage }>()
const router = useRouter()
const list = ref<InstanceType<typeof SystemList>>()
const editor = ref<InstanceType<typeof MenuEditor>>()
const columns = ['name', 'nodeType', 'permissionCode', 'sortNo', 'visible']
const nodes = ref<Node[]>([]), registered = ref<Registered[]>([]), version = ref('')
const folded = ref<string[]>([])
const table = computed(() => toRows(nodes.value))

function setTree(result: List<Row>) {
  const data = result as MenuList
  nodes.value = data.items
  registered.value = data.pages ?? []
  version.value = data.version
}
function toRows(items: Node[], level = 0): (Node & { level: number })[] {
  return items.flatMap(n => [{ ...n, level }, ...(folded.value.includes(n.id) ? [] : toRows(n.children, level + 1))])
}
function toggle(id: string) {
  folded.value = folded.value.includes(id) ? folded.value.filter(x => x !== id) : [...folded.value,id]
}
function editRole(id: string) {
  void router.push({ path: '/system/roles', query: { role: id } })
}
</script>

<template>
  <SystemList :request="listMenus" ref="list" :page="page" :columns="columns" :paginated="false" :display-rows="table" @loaded="setTree">
    <template #create="{ disabled }">
      <button v-if="canWrite('menu.write')" class="primary" :disabled="disabled" @click="editor?.open(undefined,'create')">＋ 新增菜单</button>
    </template>
    <template #toolbar>
      <div class="actions">
        <button @click="folded=[]">全部展开</button>
        <button @click="folded=flatten(nodes).map(row=>row.id)">收起</button>
      </div>
    </template>
    <template #name="{ row }">
      <span :style="{paddingLeft:Math.min(80,Number(row.level)*16)+'px'}">
        <button v-if="(row.children as Node[]).length" class="text" :aria-expanded="!folded.includes(String(row.id))" :aria-label="'切换'+row.name" @click="toggle(String(row.id))">{{folded.includes(String(row.id))?'＋':'−'}}</button>
      </span>
      <span>{{format('name',row.name)}}</span>
    </template>
    <template #visible="{ row }">
      <span>{{row.nodeType==='BUTTON' ? format('adminOnly',row.adminOnly) : format('visible',row.visible)}}</span>
    </template>
    <template #actions="{ row }">
      <button class="text" @click="editor?.open(row)">详情</button>
      <template v-if="canWrite('menu.write')">
        <button class="text" v-if="row.nodeType!=='BUTTON'" @click="editor?.open(row,'edit')">编辑</button>
        <button class="text remove" @click="editor?.open(row,'delete')">删除</button>
      </template>
    </template>
    <MenuEditor ref="editor" :nodes="nodes" :pages="registered" :version="version"
      @saved="list?.saved()" @reload="list?.load()" @role="editRole" />
  </SystemList>
</template>
