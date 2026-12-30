<script setup lang="ts">
import { ref } from 'vue'
import { listPermissions } from '../../../api/system/permission'
import type { StandardPage } from '../../../router/pages'
import { format, labels } from '../../../utils/system/display'
import EditorDialog from '../components/EditorDialog.vue'
import SystemList from '../components/SystemList.vue'

defineProps<{ page: StandardPage }>()
const detail = ref<InstanceType<typeof EditorDialog>>()
const columns = ['name', 'code', 'sensitivity', 'origin', 'adminOnly', 'lifecycle']
const filters = { name: labels.name, code: labels.code, routeKey: labels.routeKey }
</script>

<template>
  <SystemList :request="listPermissions" :page="page" :columns="columns" :filters="filters">
    <template #filters="{ query }">
      <label>{{labels.adminOnly}}
        <select :value="query.adminOnly || ''" @change="query.adminOnly=($event.target as HTMLSelectElement).value">
          <option value="">全部</option>
          <option v-for="v in ['true','false']" :value="v" :key="v">{{format('adminOnly',v==='true')}}</option>
        </select>
      </label>
    </template>
    <template #actions="{ row }">
      <button class="text" @click="detail?.open(row)">详情</button>
    </template>
    <EditorDialog ref="detail" resource="permission" />
  </SystemList>
</template>
