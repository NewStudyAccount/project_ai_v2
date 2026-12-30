<script lang="ts">
import type { Row } from '../../../types/common'

const titles = {
  detail: '详情', create: '新增', edit: '编辑', copy: '复制角色', delete: '删除',
  status: '调整状态', rules: '角色权限', binding: '分配角色', effective: '有效权限',
}
export type Mode = keyof typeof titles
export interface Change {
  submit: () => Promise<unknown>
  note: string
  failureMessage?: string
}
</script>

<script setup lang="ts">
import { computed, nextTick, ref } from 'vue'
import { ApiError } from '../../../api/client'
import { fields, attributes, lookup } from '../../../stores/system/dictionary'
import DictTag from '../../../components/dictionary/DictTag.vue'
import type { StandardKey } from '../../../router/pages'
import { format, labels } from '../../../utils/system/display'

const props = defineProps<{
  resource: StandardKey
  detail?: (id: string) => Promise<Row>
  load?: (row: Row, mode: Mode) => Promise<Row>
  prepare?: (row: Row, mode: Mode, reason: string) => Change
  reloadConflict?: (row: Row, mode: Mode) => Promise<{ stale: string; removed?: string } | { row: Row }>
  locked?: (row: Row, mode: Mode) => boolean
  disabled?: boolean
}>()
const emit = defineEmits<{ saved: []; reload: []; reset: [] }>()
const dialog = ref<HTMLDialogElement>(), confirmation = ref<HTMLDialogElement>()
const mode = ref<Mode>('detail'), current = ref<Row>({})
const busy = ref(false), saving = ref(false), loaded = ref(false)
const error = ref(''), reason = ref(''), summary = ref('')
const conflicts = ref<ApiError['conflicts']>([])
const writing = computed(() => !!props.prepare && !['detail','effective'].includes(mode.value) && !props.locked?.(current.value, mode.value))
const dangerous = computed(() => mode.value==='delete' || mode.value==='status' && !!current.value.enabled)
let ticket = 0
let change: Change
let stale = ''

function fail(e: unknown) {
  error.value = e instanceof Error ? e.message : '请求失败，请核实后重试'
  conflicts.value = e instanceof ApiError ? e.conflicts : []
}
async function open(row: Row = {}, action: Mode = 'detail') {
  const mine = ++ticket
  const remote = row.id ? props.detail : undefined
  current.value = remote ? { id: row.id, name: row.name, displayName: row.displayName } : row
  mode.value = action
  stale = ''
  error.value = reason.value = ''
  conflicts.value = []
  loaded.value = false
  busy.value = true
  dialog.value?.showModal()
  try {
    const source = remote ? await remote(String(row.id)) : row
    if (mine !== ticket) return
    const data = props.load ? await props.load(source, action) : source
    if (mine !== ticket) return
    current.value = data
    loaded.value = true
  } catch (e) {
    if (mine === ticket) fail(e)
  } finally {
    if (mine === ticket) busy.value = false
  }
}
defineExpose({ open, fail })

function prepare() {
  if (saving.value || busy.value || !writing.value || !loaded.value || !props.prepare) return
  error.value = ''
  if (!reason.value.trim()) { error.value = '请填写操作原因'; return }
  try {
    change = props.prepare(current.value, mode.value, reason.value.trim())
  } catch (e) {
    fail(e)
    return
  }
  const row = current.value
  summary.value = [stale, String(row.name ?? row.displayName ?? row.id ?? ''), change.note, '原因　'+reason.value].filter(Boolean).join('\n')
  confirmation.value?.showModal()
}

async function reloadConflict() {
  try {
    if (!props.reloadConflict && !props.detail) return
    const result = props.reloadConflict
      ? await props.reloadConflict(current.value, mode.value)
      : { row: await props.detail!(String(current.value.id)) }
    if ('stale' in result) {
      stale = result.stale
      if (result.removed) {
        loaded.value = false
        error.value = result.removed
      } else error.value += '。' + stale
      return
    }
    const latest = result.row
    current.value = latest
    stale = '最新版本　'+latest.version+' · '+(latest.name||latest.id)+' · '+format('enabled',latest.enabled)
    error.value += '。已重读，下一步将按最新记录重新对比。'
  } catch {
    loaded.value = false
    error.value = '无法重读最新记录，请关闭并重新打开'
  }
}
async function submit() {
  if (saving.value || !loaded.value) return
  saving.value = true
  try {
    await change.submit()
    confirmation.value?.close()
    dialog.value?.close()
    emit('saved')
  } catch (e) {
    confirmation.value?.close()
    fail(e)
    if (change.failureMessage) {
      loaded.value = false
      emit('reload')
      error.value += change.failureMessage
    } else if (e instanceof ApiError && e.status===412) {
      await reloadConflict()
    } else if (!(e instanceof ApiError) || e.status>=500) error.value += '。请核实是否已生效，不会自动重新提交。'
    await nextTick()
    dialog.value?.querySelector<HTMLElement>('[role=alert]')?.focus()
  } finally { saving.value = false }
}
function close() {
  if (!saving.value) dialog.value?.close()
}
function reset() {
  ticket++
  current.value = {}
  reason.value = ''
  mode.value = 'detail'
  emit('reset')
}
</script>

<template>
  <dialog ref="dialog" aria-labelledby="editor-title" @close="reset" @cancel="saving&&$event.preventDefault()">
    <form @submit.prevent="prepare">
      <div class="actions"><h2 id="editor-title">{{titles[mode]}} {{current.name||current.displayName}}</h2>
        <button type="button" class="text" aria-label="关闭" :disabled="saving" @click="close">关闭</button></div>
      <p v-if="busy">加载中…</p>
      <template v-else-if="loaded">
        <slot name="before" :current="current" :mode="mode" />
        <dl v-if="mode==='detail'">
          <template v-for="(v,k) in current" :key="k">
            <template v-if="labels[k]">
              <dt>{{labels[k]}}</dt>
              <dd><DictTag v-if="k===attributes[resource]" :option="lookup(fields[resource],v)" :value="String(v)" show-state/><template v-else>{{format(k,v)}}</template></dd>
            </template>
          </template>
          <slot name="fields" :current="current" />
        </dl>
        <slot :current="current" :mode="mode" />
        <label v-if="writing">操作原因<textarea v-model="reason" rows="3" maxlength="500" placeholder="请勿填写个人资料或凭据" required></textarea></label>
      </template>
      <p v-if="error" role="alert" tabindex="-1">{{error}}</p>
      <slot name="conflicts" :conflicts="conflicts" />
      <footer v-if="writing&&!busy&&loaded"><button type="button" @click="close">取消</button>
        <button class="primary" :disabled="saving||disabled">下一步</button></footer>
    </form>
  </dialog>
  <dialog ref="confirmation" class="confirm" aria-labelledby="confirm-title" @cancel="saving&&$event.preventDefault()">
    <form @submit.prevent="submit">
      <h2 id="confirm-title">确认{{titles[mode]}}</h2><div class="preview">{{summary}}</div>
      <footer><button autofocus type="button" :disabled="saving" @click="confirmation?.close()">返回修改</button>
        <button :class="dangerous?'danger':'primary'" :disabled="saving">{{saving?'保存中…':'确认提交'}}</button></footer>
    </form>
  </dialog>
</template>
