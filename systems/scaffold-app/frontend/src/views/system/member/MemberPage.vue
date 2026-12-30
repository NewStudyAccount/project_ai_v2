<script setup lang="ts">
import { ref } from 'vue'
import { listMembers } from '../../../api/system/member'
import type { StandardPage } from '../../../router/pages'
import { canWrite, context, hasRole } from '../../../stores/workspace'
import { format, labels } from '../../../utils/system/display'
import SystemList from '../components/SystemList.vue'
import MemberEditor from './MemberEditor.vue'

defineProps<{ page: StandardPage }>()
const list = ref<InstanceType<typeof SystemList>>()
const editor = ref<InstanceType<typeof MemberEditor>>()
const columns = ['displayName', 'id', ...(hasRole('ADMIN') ? ['systemRole'] : []), 'roles', 'enabled', 'pendingEnabled']
const filters = { id: '成员 ID', roleId: labels.roleId, enabled: labels.enabled }
</script>

<template>
  <SystemList :request="listMembers" ref="list" :page="page" :columns="columns" :filters="filters">
    <template #create="{ disabled }">
      <button v-if="canWrite('member.add')" class="primary" :disabled="disabled || !context?.directory" @click="editor?.open(undefined,'create')">＋ 添加成员</button>
    </template>
    <template #toolbar>
      <p v-if="!context?.directory">未开通目录，当前仅显示本地成员信息。成员首次登录后自动建档。</p>
    </template>
    <template #displayName="{ row }">
      <span>{{row.displayName || (context?.directory ? '不可用用户' : '未开通目录')}}</span>
    </template>
    <template #systemRole="{ row }">
      <span>{{row.systemRole ? format('systemRole',row.systemRole) : '未获授权'}}</span>
    </template>
    <template #actions="{ row }">
      <button class="text" @click="editor?.open(row)">详情</button>
      <button class="text" v-if="row.pendingEnabled==null && canWrite('member.grant')" @click="editor?.open(row,'binding')">附加角色</button>
    </template>
    <MemberEditor ref="editor" @saved="list?.saved()" @reload="list?.load()" />
  </SystemList>
</template>
