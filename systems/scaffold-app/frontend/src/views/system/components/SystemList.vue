<script setup lang="ts">
import { computed, onMounted, onUnmounted, reactive, ref, watch } from 'vue'
import { refresh } from '../../../api/client'
import type { CursorQuery, List, Row } from '../../../types/common'
import { fields, attributes, useDictionary, lookup } from '../../../stores/system/dictionary'
import DictChoice from '../../../components/dictionary/DictChoice.vue'
import DictTag from '../../../components/dictionary/DictTag.vue'
import type { StandardPage } from '../../../router/pages'
import { context, hasPermission } from '../../../stores/workspace'
import { format, labels } from '../../../utils/system/display'

const props = withDefaults(defineProps<{
  request: (params: CursorQuery) => Promise<List<Row>>
  page: StandardPage
  columns: string[]
  filters?: Record<string, string>
  paginated?: boolean
  displayRows?: Row[]
}>(), { paginated: true })
const emit = defineEmits<{ loaded: [data: List<Row>] }>()
const key = props.page.key
const dict = useDictionary(fields[key])
const query = reactive<Record<string,string>>({})
const rows = ref<Row[]>([])
const table = computed(() => props.displayRows ?? rows.value)
const loading = ref(false), error = ref(''), feedback = ref('')
const history = ref<string[]>(['']), next = ref('')
let sequence = 0

async function load(reset=false) {
  if(reset) history.value=['']
  const mine=++sequence
  loading.value=true
  error.value=''
  try {
    const params: CursorQuery & Record<string, string | boolean | number> = {}
    for(const [field,value] of Object.entries(query)) if(value)
      params[field] = ['from','to'].includes(field) ? new Date(value).toISOString()
        : ['enabled','adminOnly'].includes(field) ? value === 'true' : value.trim()
    const cursor=history.value.at(-1)
    if(cursor) params.cursor = cursor
    const data=await props.request(params)
    if(mine!==sequence) return
    rows.value=data.items
    emit('loaded', data)
    next.value=data.nextCursor??''
  } catch(e) {
    if(mine===sequence) error.value=e instanceof Error?e.message:'加载失败'
  } finally {if(mine===sequence) loading.value=false}
}
async function saved() {
  feedback.value='变更已保存'
  await refresh(true)
  if(hasPermission('sys.'+key+'.read')) await load(true)
}
function clear() { Object.keys(query).forEach(k=>delete query[k]);void load(true) }

onMounted(() => void load())
watch(() => context.value?.policyVersion, () => void load())
onUnmounted(() => { sequence++ })
defineExpose({ load, saved })
</script>

<template>
  <section class="screen">
    <div class="heading">
      <div><h1>{{page.title}}</h1><p>{{page.help}}</p></div>
      <slot name="create" :disabled="loading || !!error" />
    </div>
    <div class="panel">
      <p v-if="dict.error.value" role="alert">{{dict.error.value}} <button @click="dict.refresh">重试字典</button></p>
      <form v-if="filters" class="filters" @submit.prevent="load(true)">
        <label v-for="(label, field) in filters" :key="field">{{label}}
          <DictChoice v-if="field===attributes[key]" :view="dict.view.value" :model-value="query[field]" history placeholder="全部"
            @update:model-value="query[field]=String($event||'')"/>
          <input v-else :type="['from','to'].includes(field)?'datetime-local':'text'" v-model="query[field]">
        </label>
        <slot name="filters" :query="query" />
        <button class="primary" :disabled="loading">查询</button>
        <button type="button" @click="clear">重置</button>
      </form>
      <slot name="toolbar" />
      <p v-if="feedback" role="status">{{ feedback }}</p>
      <p v-if="error" role="alert">{{error}} <button @click="load()">重试</button></p>
      <p v-if="loading" class="empty" aria-live="polite">{{table.length?'更新中…':'加载中…'}}</p>
      <div v-else-if="!error&&!table.length" class="empty">
        {{Object.values(query).some(Boolean)?'没有符合条件的记录':'暂无记录'}}
        <button v-if="Object.values(query).some(Boolean)" @click="clear">清除筛选</button>
      </div>
      <div v-else-if="!error" class="table-wrap">
        <table>
          <thead><tr><th v-for="col in columns" :key="col">{{labels[col]}}</th><th>操作</th></tr></thead>
          <tbody><tr v-for="row in table" :key="String(row.id||row.code)">
            <td v-for="col in columns" :key="col" :data-label="labels[col]">
              <slot :name="col" :row="row">
                <DictTag v-if="col===attributes[key]" :option="lookup(fields[key],row[col])" :value="String(row[col])" :show-state="!!dict.view.value"/>
                <span v-else :class="{badge:['enabled','lifecycle','outcome'].includes(col),positive:row[col]===true||['SUCCESS','ACTIVE'].includes(String(row[col]))}">{{format(col,row[col])}}</span>
              </slot>
            </td>
            <td><slot name="actions" :row="row" /></td>
          </tr></tbody>
        </table>
      </div>
      <footer v-if="paginated">
        <span>第 {{history.length}} 页</span>
        <div class="actions">
          <button :disabled="loading||history.length===1" @click="history.pop();load()">上一页</button>
          <button :disabled="loading||!next" @click="history.push(next);load()">下一页</button>
        </div>
      </footer>
      <slot />
    </div>
  </section>
</template>
