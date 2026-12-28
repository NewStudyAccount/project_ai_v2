<script setup lang="ts">
import { ref, watch } from 'vue'
import type { Grant, SystemRole } from './api'

const props = defineProps<{ grant: Grant; protectedAccount: boolean; disabled: boolean }>()
const emit = defineEmits<{ save: [grant: Grant, role: SystemRole | null] }>()
const checked = ref(false)
const role = ref<SystemRole>('DEFAULT')
watch(() => props.grant, value => {
  checked.value = value.granted
  role.value = value.role || 'DEFAULT'
}, { immediate: true })
</script>

<template>
  <div class="grant-row">
    <label class="check">
      <input v-model="checked" type="checkbox" :disabled="disabled || protectedAccount"
        @change="role = 'DEFAULT'">
      {{ grant.system.name }} {{ grant.system.status === 'DISABLED' ? '（停用）' : '' }}
    </label>
    <small>{{ grant.system.systemKey }} · {{ grant.implicit ? '默认准入' : grant.granted ? '显式授权' : '未授权' }}
      {{ grant.role === 'ADMIN' ? ' · 系统管理员' : grant.granted ? ' · 初始角色' : '' }}</small>
    <label v-if="checked">系统角色
      <select v-model="role" :disabled="disabled">
        <option value="DEFAULT">初始角色</option>
        <option value="ADMIN">系统管理员</option>
      </select>
    </label>
    <button type="button" :class="checked ? 'primary' : 'link red'"
      :disabled="disabled || (checked ? role : null) === grant.role"
      @click="emit('save', grant, checked ? role : null)">
      {{ !checked && grant.granted ? '撤销授权' : '保存授权' }}
    </button>
  </div>
</template>

<style scoped>
.grant-row { display: grid; gap: 10px; padding: 16px 0; border-bottom: 1px solid var(--ui-divider) }
.grant-row button { justify-self: end }
</style>
