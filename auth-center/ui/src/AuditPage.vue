<script setup lang="ts">
import { reactive, ref } from 'vue'
import { type Event } from './api'
import { usePage } from './usePage'
import ListFooter from './ListFooter.vue'
import SideDrawer from './SideDrawer.vue'

const filters = reactive({ from: '', to: '', q: '', actorUserId: '', action: '', result: '' })
const query = ref('')
const rangeError = ref('')
const detail = ref<Event | null>(null)
const { rows, busy, error, success, cursor, next, load, page } = usePage<Event>(() => query.value ? '/admin/audit-events?' + query.value : '/admin/audit-events')

function search(reset = false) {
  rangeError.value = ''
  if (!reset && filters.from && filters.to) {
    const start = new Date(filters.from).getTime()
    const end = new Date(filters.to).getTime()
    if (!Number.isFinite(start) || !Number.isFinite(end) || end <= start) {
      rangeError.value = '结束时间必须晚于开始时间。'
      return
    }
    if (end - start > 31 * 86400 * 1000) {
      rangeError.value = '查询时间跨度不能超过 31 天。'
      return
    }
  }
  const params = new URLSearchParams()
  for (const key of Object.keys(filters) as (keyof typeof filters)[]) {
    if (reset) filters[key] = ''
    if (filters[key]) params.set(key, key === 'from' || key === 'to' ? new Date(filters[key]).toISOString() : filters[key])
  }
  query.value = params.toString()
  void load('', [])
}
</script>

<template>
  <div>
    <h1>审计记录</h1>
    <p class="page-sub">默认查看最近 24 小时脱敏安全与管理事件，最长 31 天，不含结束时刻。</p>
  </div>
  <section class="sheet">
    <form class="filters" @submit.prevent="search()">
      <label>开始时间<input v-model="filters.from" type="datetime-local"></label>
      <label>结束时间<input v-model="filters.to" type="datetime-local"></label>
      <label>关键词<input v-model.trim="filters.q" placeholder="主体/目标 ID/追踪号" maxlength="100"></label>
      <label>操作人 ID<input v-model.trim="filters.actorUserId" maxlength="64"></label>
      <label>动作<input v-model.trim="filters.action" placeholder="例如 LOGIN" maxlength="64"></label>
      <label>结果
        <select v-model="filters.result">
          <option value="">全部</option>
          <option value="SUCCESS">成功</option>
          <option value="DENIED">拒绝</option>
          <option value="FAILURE">失败</option>
        </select>
      </label>
      <button class="primary" :disabled="busy">查询</button>
      <button type="button" :disabled="busy" @click="search(true)">清除</button>
    </form>
    <p v-if="rangeError" role="alert">{{ rangeError }}</p>
    <table>
      <thead><tr><th>时间与动作</th><th>操作主体</th><th>对象</th><th>结果与追踪号</th><th>详情</th></tr></thead>
      <tbody>
        <tr v-for="e in rows" :key="e.eventId">
          <td data-label="操作"><span class="mono">{{ e.action }}</span><small>{{ new Date(e.occurredAt).toLocaleString() }}</small></td>
          <td data-label="主体">{{ e.actorType }}<small class="mono">{{ e.actorUserId || e.actorRef || '-' }}</small></td>
          <td data-label="对象">{{ e.targetType || '-' }}<small class="mono">{{ e.targetId || '-' }}</small></td>
          <td data-label="结果">
            <span :class="'tag ' + e.result">{{ e.result === 'SUCCESS' ? '成功' : e.result === 'DENIED' ? '拒绝' : '失败' }}</span>
            <small class="mono">{{ e.traceId }}</small>
          </td>
          <td data-label="详情"><button type="button" class="link" @click="detail = e">查看</button></td>
        </tr>
      </tbody>
    </table>
    <ListFooter v-bind="{ busy, error, success, cursor, next, empty: !rows.length }" @page="page" @reload="load()" />
  </section>

  <SideDrawer :open="!!detail" title="审计事件详情" @close="detail = null">
    <template v-if="detail">
      <div class="kv"><span>事件 ID</span><span class="mono">{{ detail.eventId }}</span></div>
      <div class="kv"><span>发生时间</span><span>{{ new Date(detail.occurredAt).toLocaleString() }}</span></div>
      <div class="kv"><span>动作</span><span class="mono">{{ detail.action }}</span></div>
      <div class="kv"><span>结果</span><span>{{ detail.result }}</span></div>
      <div class="kv"><span>操作主体</span><span class="mono">{{ detail.actorType }} / {{ detail.actorUserId || detail.actorRef || '-' }}</span></div>
      <div class="kv"><span>目标对象</span><span class="mono">{{ detail.targetType || '-' }} / {{ detail.targetId || '-' }}</span></div>
      <div class="kv"><span>追踪号</span><span class="mono">{{ detail.traceId }}</span></div>
      <div v-if="detail.safeDetails">
        <div v-if="detail.safeDetails.afterRole" class="kv"><span>系统角色</span>
          <span>{{detail.safeDetails.systemKey}} · {{detail.safeDetails.beforeRole}} → {{detail.safeDetails.afterRole}}</span>
        </div>
        <div v-if="detail.safeDetails.memberVersion" class="kv"><span>成员状态</span>
          <span>{{detail.safeDetails.systemKey ? `${detail.safeDetails.systemKey} · ` : ''}}{{detail.safeDetails.enabled?'启用':'停用'}} · 版本 {{detail.safeDetails.memberVersion}}</span>
        </div>
        <small style="margin-bottom:6px">脱敏详情（safeDetails）</small>
        <pre class="mono" style="margin:0;padding:12px;border-radius:8px;background:var(--ui-canvas);border:1px solid var(--ui-divider);overflow:auto">{{ JSON.stringify(detail.safeDetails, null, 2) }}</pre>
      </div>
    </template>
    <template #footer>
      <button type="button" @click="detail = null">关闭</button>
    </template>
  </SideDrawer>
</template>
