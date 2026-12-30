<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import {
  createCategory,
  deleteCategory,
  listCategories,
  toggleCategoryEnabled,
  updateCategory,
} from '../../../api/blog/category'
import type { CategoryView } from '../../../types/blog'
import { hasPermission } from '../../../stores/workspace'
import { time as formatTime } from '../../../utils/date'
import '../../../assets/blog.css'

const router = useRouter()
const canWrite = computed(() => hasPermission('blog.category.write'))

const items = ref<CategoryView[]>([])
const loading = ref(false)
const busy = ref(false)
const error = ref('')
const feedback = ref('')
const collapsed = ref<Set<string>>(new Set())

const filter = reactive({ keyword: '', status: 'ALL' as 'ALL' | 'ENABLED' | 'DISABLED' })

const formDialog = ref<HTMLDialogElement>()
const confirmDialog = ref<HTMLDialogElement>()
const cancelConfirmBtn = ref<HTMLButtonElement>()

const editing = ref<CategoryView | null>(null)
const form = reactive({
  parentId: '' as string,
  code: '',
  name: '',
  description: '',
  sortNo: 10,
  enabled: true,
})
const formError = ref('')

const confirmTarget = ref<CategoryView | null>(null)
const confirmMode = ref<'delete' | 'block'>('delete')
const confirmMessage = ref('')

const isFiltering = computed(() => Boolean(filter.keyword.trim() || filter.status !== 'ALL'))

const byId = computed(() => new Map(items.value.map(c => [c.id, c])))

function ancestorIds(id: string): string[] {
  const out: string[] = []
  const seen = new Set<string>()
  let cur = byId.value.get(id)
  while (cur?.parentId && !seen.has(cur.parentId)) {
    seen.add(cur.parentId)
    out.push(cur.parentId)
    cur = byId.value.get(cur.parentId)
  }
  return out
}

function descendantIds(rootId: string): Set<string> {
  const out = new Set<string>()
  const queue = [rootId]
  while (queue.length) {
    const pid = queue.shift()!
    for (const c of items.value) {
      if (c.parentId === pid && !out.has(c.id)) {
        out.add(c.id)
        queue.push(c.id)
      }
    }
  }
  return out
}

const visibleItems = computed(() => {
  if (isFiltering.value) return items.value
  return items.value.filter(c => !ancestorIds(c.id).some(aid => collapsed.value.has(aid)))
})

const parentOptions = computed(() => {
  const excluded = new Set<string>()
  if (editing.value) {
    excluded.add(editing.value.id)
    for (const d of descendantIds(editing.value.id)) excluded.add(d)
  }
  return items.value.filter(c => !excluded.has(c.id) && c.depth < 5)
})

async function load() {
  loading.value = true
  error.value = ''
  try {
    items.value = await listCategories({
      keyword: filter.keyword.trim() || undefined,
      enabled: filter.status === 'ALL' ? undefined : filter.status === 'ENABLED',
    })
  } catch (e) {
    error.value = e instanceof Error ? e.message : '加载分类失败'
  } finally {
    loading.value = false
  }
}

function toggleExpand(id: string) {
  const next = new Set(collapsed.value)
  if (next.has(id)) next.delete(id)
  else next.add(id)
  collapsed.value = next
}

function expandAll() { collapsed.value = new Set() }
function collapseAll() {
  collapsed.value = new Set(items.value.filter(c => c.childCount > 0).map(c => c.id))
}

function resetFilter() {
  filter.keyword = ''
  filter.status = 'ALL'
  void load()
}

function openCreate(parentId: string | null) {
  editing.value = null
  form.parentId = parentId ?? ''
  form.code = ''
  form.name = ''
  form.description = ''
  form.sortNo = 10
  form.enabled = true
  formError.value = ''
  formDialog.value?.showModal()
}

function openEdit(cat: CategoryView) {
  editing.value = cat
  form.parentId = cat.parentId ?? ''
  form.code = cat.code
  form.name = cat.name
  form.description = cat.description ?? ''
  form.sortNo = cat.sortNo
  form.enabled = cat.enabled
  formError.value = ''
  formDialog.value?.showModal()
}

async function submitForm() {
  formError.value = ''
  const name = form.name.trim()
  const code = form.code.trim().toLowerCase()
  if (!name) { formError.value = '请输入分类名称'; return }
  if (!/^[a-z0-9][a-z0-9-]{0,63}$/.test(code)) {
    formError.value = '分类编码仅支持小写字母、数字和连字符'
    return
  }
  busy.value = true
  try {
    const payload = {
      parentId: form.parentId || null,
      code,
      name,
      description: form.description.trim() || null,
      sortNo: Number(form.sortNo) || 0,
      enabled: form.enabled,
    }
    if (editing.value) {
      await updateCategory(editing.value.id, { ...payload, version: editing.value.version })
      feedback.value = `已更新分类「${name}」`
    } else {
      await createCategory(payload)
      if (form.parentId) {
        const next = new Set(collapsed.value)
        next.delete(form.parentId)
        collapsed.value = next
      }
      feedback.value = `已新建分类「${name}」`
    }
    formDialog.value?.close()
    await load()
  } catch (e) {
    formError.value = e instanceof Error ? e.message : '保存分类失败'
  } finally {
    busy.value = false
  }
}

async function onToggleEnabled(cat: CategoryView) {
  busy.value = true
  error.value = ''
  try {
    await toggleCategoryEnabled(cat.id, !cat.enabled, cat.version)
    feedback.value = cat.enabled ? `已停用分类「${cat.name}」` : `已启用分类「${cat.name}」`
    await load()
  } catch (e) {
    error.value = e instanceof Error ? e.message : '更新状态失败'
  } finally {
    busy.value = false
  }
}

function askDelete(cat: CategoryView) {
  confirmTarget.value = cat
  if (cat.childCount > 0) {
    confirmMode.value = 'block'
    confirmMessage.value = `分类「${cat.name}」下仍包含 ${cat.childCount} 个子分类，请先删除或移出子分类后再删除。`
  } else if (cat.directPostCount > 0) {
    confirmMode.value = 'block'
    confirmMessage.value = `分类「${cat.name}」当前仍被 ${cat.directPostCount} 篇文章引用，请先迁移或删除关联文章后再删除。`
  } else {
    confirmMode.value = 'delete'
    confirmMessage.value = `确认永久删除空闲分类「${cat.path}」吗？此操作不可撤销。`
  }
  confirmDialog.value?.showModal()
  cancelConfirmBtn.value?.focus()
}

async function executeDelete() {
  if (!confirmTarget.value || confirmMode.value !== 'delete') return
  busy.value = true
  error.value = ''
  try {
    await deleteCategory(confirmTarget.value.id, confirmTarget.value.version)
    feedback.value = `已删除分类「${confirmTarget.value.name}」`
    confirmDialog.value?.close()
    await load()
  } catch (e) {
    error.value = e instanceof Error ? e.message : '删除分类失败'
    confirmDialog.value?.close()
  } finally {
    busy.value = false
  }
}

function jumpToPosts(catId: string) {
  void router.push({ name: 'blogPost', query: { categoryId: catId } })
}

function indentLabel(cat: CategoryView) {
  return (cat.depth > 1 ? '\u3000'.repeat(cat.depth - 1) + '└ ' : '') + cat.name
}

onMounted(() => { void load() })
</script>

<template>
  <section class="screen blog-page">
    <div class="crumb">博客内容管理　/　分类管理</div>
    <div class="heading">
      <div>
        <h1>分类管理</h1>
        <p>支持最多 5 级树形分类、父级调整（自动防成环）、启停与删前子分类/文章引用拦截。</p>
      </div>
      <div class="actions">
        <button type="button" @click="expandAll">全部展开</button>
        <button type="button" @click="collapseAll">全部折叠</button>
        <button v-if="canWrite" type="button" class="primary" @click="openCreate(null)">+ 新建一级分类</button>
      </div>
    </div>

    <p v-if="error" role="alert">{{ error }}</p>
    <p v-if="feedback" role="status">{{ feedback }}</p>

    <form class="blog-panel blog-filters" @submit.prevent="load">
      <label class="grow-search">
        分类名称 / 编码
        <input v-model="filter.keyword" placeholder="按名称或编码筛选（自动保留上级路径）">
      </label>
      <label>
        状态
        <select v-model="filter.status" @change="load">
          <option value="ALL">全部状态</option>
          <option value="ENABLED">启用</option>
          <option value="DISABLED">停用</option>
        </select>
      </label>
      <button type="submit" :disabled="loading">查询</button>
      <button type="button" :disabled="!isFiltering" @click="resetFilter">重置</button>
    </form>

    <div class="blog-panel">
      <div v-if="loading && !items.length" class="empty"><p>正在加载分类树…</p></div>
      <div v-else-if="!visibleItems.length" class="empty">
        <p>{{ isFiltering ? '没有匹配的分类节点' : '暂无分类，请先新建一级分类' }}</p>
        <button v-if="isFiltering" type="button" @click="resetFilter">重置筛选</button>
      </div>
      <div v-else class="table-wrap">
        <table>
          <thead>
            <tr>
              <th>分类层级结构</th>
              <th>编码</th>
              <th>说明</th>
              <th>排序</th>
              <th>关联文章</th>
              <th>状态</th>
              <th>更新时间</th>
              <th>操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="cat in visibleItems" :key="cat.id">
              <td>
                <div class="tree-cell" :style="{ paddingLeft: `${(cat.depth - 1) * 22}px` }">
                  <button
                    v-if="cat.childCount > 0"
                    type="button"
                    class="tree-toggle"
                    :aria-label="collapsed.has(cat.id) ? '展开子分类' : '折叠子分类'"
                    @click="toggleExpand(cat.id)"
                  >
                    {{ collapsed.has(cat.id) ? '▸' : '▾' }}
                  </button>
                  <span v-else class="tree-spacer" aria-hidden="true">{{ cat.depth > 1 ? '└' : '•' }}</span>
                  <span class="lvl-tag">{{ cat.depth }}级</span>
                  <span>{{ cat.name }}</span>
                  <small v-if="cat.childCount > 0">({{ cat.childCount }})</small>
                </div>
              </td>
              <td><code>{{ cat.code }}</code></td>
              <td>{{ cat.description || '—' }}</td>
              <td>{{ cat.sortNo }}</td>
              <td>
                <template v-if="cat.totalPostCount > 0">
                  <button type="button" class="text" @click="jumpToPosts(cat.id)">
                    {{ cat.childCount > 0 ? `共 ${cat.totalPostCount} 篇` : `${cat.directPostCount} 篇` }}
                  </button>
                  <small v-if="cat.childCount > 0 && cat.directPostCount !== cat.totalPostCount" style="display:block">
                    本级 {{ cat.directPostCount }} 篇
                  </small>
                </template>
                <span v-else>0 篇</span>
              </td>
              <td>
                <span class="blog-badge dot" :class="cat.enabled ? 'success' : 'neutral'">
                  {{ cat.enabled ? '启用' : '停用' }}
                </span>
              </td>
              <td><small>{{ formatTime(cat.updatedAt) }}</small></td>
              <td>
                <div v-if="canWrite" class="actions">
                  <button v-if="cat.depth < 5" type="button" class="text" @click="openCreate(cat.id)">+ 子分类</button>
                  <button type="button" class="text" @click="openEdit(cat)">编辑</button>
                  <button type="button" class="text" :disabled="busy" @click="onToggleEnabled(cat)">
                    {{ cat.enabled ? '停用' : '启用' }}
                  </button>
                  <button type="button" class="text remove" :disabled="busy" @click="askDelete(cat)">删除</button>
                </div>
                <small v-else>只读</small>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
    </div>

    <dialog ref="formDialog">
      <form @submit.prevent="submitForm">
        <div class="heading" style="margin-bottom:0">
          <h2>{{ editing ? '编辑分类' : '新建分类' }}</h2>
          <button type="button" class="text" @click="formDialog?.close()">关闭</button>
        </div>
        <p v-if="formError" role="alert">{{ formError }}</p>
        <label>
          上级分类（留空为顶级一级分类）
          <select v-model="form.parentId">
            <option value="">无（顶级一级分类）</option>
            <option v-for="opt in parentOptions" :key="opt.id" :value="opt.id">
              {{ indentLabel(opt) }}
            </option>
          </select>
        </label>
        <label>
          分类名称 *
          <input v-model="form.name" maxlength="40" required placeholder="例如：后端架构">
        </label>
        <label>
          分类编码 *（小写字母、数字或连字符）
          <input v-model="form.code" maxlength="64" required placeholder="例如：backend-arch">
        </label>
        <label>
          排序号（升序）
          <input v-model.number="form.sortNo" type="number" min="0" max="9999">
        </label>
        <label>
          状态
          <select v-model="form.enabled">
            <option :value="true">启用</option>
            <option :value="false">停用（仅历史文章回显）</option>
          </select>
        </label>
        <label>
          分类说明
          <textarea v-model="form.description" rows="3" maxlength="200" placeholder="说明该分类收录的主题范围"></textarea>
        </label>
        <div class="actions">
          <button type="button" @click="formDialog?.close()">取消</button>
          <button type="submit" class="primary" :disabled="busy">{{ busy ? '保存中…' : '保存分类' }}</button>
        </div>
      </form>
    </dialog>

    <dialog ref="confirmDialog" class="confirm">
      <form @submit.prevent="executeDelete">
        <h2>{{ confirmMode === 'delete' ? '删除分类' : '无法删除分类（引用拦截）' }}</h2>
        <p>{{ confirmMessage }}</p>
        <div class="actions">
          <button ref="cancelConfirmBtn" type="button" @click="confirmDialog?.close()">
            {{ confirmMode === 'delete' ? '取消' : '我知道了' }}
          </button>
          <button v-if="confirmMode === 'delete'" type="submit" class="danger" :disabled="busy">确认删除</button>
        </div>
      </form>
    </dialog>
  </section>
</template>
