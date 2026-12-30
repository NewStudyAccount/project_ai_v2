<script setup lang="ts">
import { ref } from 'vue'
import { listAuditLogs, getAuditLog } from '../../../api/system/audit'
import type { StandardPage } from '../../../router/pages'
import EditorDialog from '../components/EditorDialog.vue'
import SystemList from '../components/SystemList.vue'
import { labels } from '../../../utils/system/display'

defineProps<{ page: StandardPage }>()
const detail = ref<InstanceType<typeof EditorDialog>>()
const columns = ['actionCode', 'targetId', 'actorId', 'outcome', 'createdAt']
const filters = {
  moduleCode: labels.moduleCode, targetId: labels.targetId, actorId: labels.actorId,
  outcome: labels.outcome, requestId: labels.requestId, from: labels.from, to: labels.to,
}
</script>

<template>
  <SystemList :request="listAuditLogs" :page="page" :columns="columns" :filters="filters">
    <template #actions="{ row }">
      <button class="text" @click="detail?.open(row)">详情</button>
    </template>
    <EditorDialog ref="detail" resource="audit" :detail="getAuditLog" />
  </SystemList>
</template>
