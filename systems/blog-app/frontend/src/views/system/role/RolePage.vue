<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { listRoles } from '../../../api/system/role'
import type { StandardPage } from '../../../router/pages'
import { canWrite, hasRole } from '../../../stores/workspace'
import { format } from '../../../utils/system/display'
import SystemList from '../components/SystemList.vue'
import RoleEditor from './RoleEditor.vue'

defineProps<{ page: StandardPage }>()
const list = ref<InstanceType<typeof SystemList>>()
const editor = ref<InstanceType<typeof RoleEditor>>()
const router = useRouter()
const columns = ['name', 'code', 'roleType', 'memberCount', 'enabled']

onMounted(() => {
  const role = router.currentRoute.value.query.role
  if (typeof role === 'string' && /^[1-9][0-9]{17}$/.test(role)) {
    void editor.value?.open({ id: role }, 'rules')
    void router.replace({ query: {} })
  }
})
</script>

<template>
  <SystemList :request="listRoles" ref="list" :page="page" :columns="columns">
    <template #create="{ disabled }">
      <button v-if="canWrite('role.write')" class="primary" :disabled="disabled" @click="editor?.open(undefined,'create')">＋ 新增角色</button>
    </template>
    <template #memberCount="{ row }">
      <span>{{row.roleType==='SYSTEM' && !hasRole('ADMIN') ? '—' : format('memberCount',row.memberCount)}}</span>
    </template>
    <template #actions="{ row }">
      <button class="text" @click="editor?.open(row)">详情</button>
      <button class="text" @click="editor?.open(row,'rules')">{{canWrite('role.grant') && (row.roleType==='CUSTOM'||row.code==='DEFAULT') ? '配置权限' : '查看权限'}}</button>
    </template>
    <RoleEditor ref="editor" @saved="list?.saved()" />
  </SystemList>
</template>
