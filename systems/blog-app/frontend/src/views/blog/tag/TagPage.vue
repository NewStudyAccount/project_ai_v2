<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { createTag, deleteTag, listTags, updateTag } from '../../../api/blog/tag'
import type { TagColor, TagView } from '../../../types/blog'
import { hasPermission } from '../../../stores/workspace'
import { time as formatTime } from '../../../utils/date'
import '../../../assets/blog.css'

const router = useRouter()
const canWrite = computed(() => hasPermission('blog.tag.write'))

const COLOR_OPTIONS: { value: TagColor; label: string }[] = [
  { value: 'primary', label: '靛蓝' },
  { value: 'info', label: '信息蓝' },
  { value: 'success', label: '青绿' },
  { value: 'warning', label: '琥珀' },
  { value: 'neutral', label: '中性灰' },
]

const items = ref<TagView[]>([])
const loading = ref(false)
const busy = ref(false)
const keyword = ref('')
const error = ref('')
const feedback = ref('')

const formDialog = ref<HTMLDialogElement>()
const confirmDialog = ref<HTMLDialogElement>()
const cancelConfirmBtn = ref<HTMLButtonElement>()

const editing = ref<TagView | null>(null)
const form = reactive({ code: '', name: '', color: 'primary' as TagColor })
const formError = ref('')

const targetTag = ref<TagView | null>(null)
const confirmBlocked = ref(false)

async function load() {
  loading.value = true
  error.value = ''
  try {
    items.value = await listTags(keyword.value.trim() || undefined)
  } catch (e) {
    error.value = e instanceof Error ? e.message : '加载标签失败'
  } finally {
    loading.value = false
  }
}

function openCreate() {
  editing.value = null
  form.code = ''
  form.name = ''
  form.color = 'primary'
  formError.value = ''
  formDialog.value?.showModal()
}

function openEdit(tag: TagView) {
  editing.value = tag
  form.code = tag.code
  form.name = tag.name
  form.color = tag.color
  formError.value = ''
  formDialog.value?.showModal()
}

async function submitForm() {
  formError.value = ''
  const name = form.name.trim()
  const code = form.code.trim().toLowerCase()
  if (!name) { formError.value = '请输入标签名称'; return }
  if (!/^[a-z0-9][a-z0-9-]{0,63}$/.test(code)) {
    formError.value = '标签编码仅支持小写字母、数字和连字符'
    return
  }
  busy.value = true
  try {
    if (editing.value) {
      await updateTag(editing.value.id, { code, name, color: form.color, version: editing.value.version })
      feedback.value = `已更新标签「${name}」`
    } else {
      await createTag({ code, name, color: form.color })
      feedback.value = `已新建标签「${name}」`
    }
    formDialog.value?.close()
    await load()
  } catch (e) {
    formError.value = e instanceof Error ? e.message : '保存标签失败'
  } finally {
    busy.value = false
  }
}

function askDelete(tag: TagView) {
  targetTag.value = tag
  confirmBlocked.value = tag.postCount > 0
  confirmDialog.value?.showModal()
  cancelConfirmBtn.value?.focus()
}

async function executeDelete() {
  if (!targetTag.value || confirmBlocked.value) return
  busy.value = true
  error.value = ''
  try {
    await deleteTag(targetTag.value.id, targetTag.value.version)
    feedback.value = `已删除标签「${targetTag.value.name}」`
    confirmDialog.value?.close()
    await load()
  } catch (e) {
    error.value = e instanceof Error ? e.message : '删除标签失败'
    confirmDialog.value?.close()
  } finally {
    busy.value = false
  }
}

function jumpToPosts(tagId: string) {
  void router.push({ name: 'blogPost', query: { tagId } })
}

onMounted(() => { void load() })
</script>

<template>
  <section class="screen blog-page">
    <div class="crumb">博客内容管理　/　标签管理</div>
    <div class="heading">
      <div>
        <h1>标签管理</h1>
        <p>维护文章多维标签词库与规范色标，被文章引用的标签删除前须先解除关联。</p>
      </div>
      <button v-if="canWrite" type="button" class="primary" @click="openCreate">+ 新建标签</button>
    </div>

    <p v-if="error" role="alert">{{ error }}</p>
    <p v-if="feedback" role="status">{{ feedback }}</p>

    <form class="blog-panel blog-filters" @submit.prevent="load">
      <label class="grow-search">
        标签名称 / 编码
        <input v-model="keyword" placeholder="按名称或编码搜索">
      </label>
      <button type="submit" :disabled="loading">查询</button>
      <button type="button" :disabled="!keyword" @click="keyword = ''; load()">重置</button>
    </form>

    <div class="blog-panel">
      <div v-if="loading && !items.length" class="empty"><p>正在加载标签…</p></div>
      <div v-else-if="!items.length" class="empty"><p>暂无标签数据</p></div>
      <div v-else class="table-wrap">
        <table>
          <thead>
            <tr>
              <th>标签预览</th>
              <th>标签名称</th>
              <th>编码</th>
              <th>关联文章</th>
              <th>创建时间</th>
              <th>操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="tag in items" :key="tag.id">
              <td><span class="blog-badge" :class="tag.color"># {{ tag.name }}</span></td>
              <td>{{ tag.name }}</td>
              <td><code>{{ tag.code }}</code></td>
              <td>
                <button v-if="tag.postCount > 0" type="button" class="text" @click="jumpToPosts(tag.id)">
                  {{ tag.postCount }} 篇
                </button>
                <span v-else>0 篇</span>
              </td>
              <td><small>{{ formatTime(tag.createdAt) }}</small></td>
              <td>
                <div v-if="canWrite" class="actions">
                  <button type="button" class="text" @click="openEdit(tag)">编辑</button>
                  <button type="button" class="text remove" :disabled="busy" @click="askDelete(tag)">删除</button>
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
          <h2>{{ editing ? '编辑标签' : '新建标签' }}</h2>
          <button type="button" class="text" @click="formDialog?.close()">关闭</button>
        </div>
        <p v-if="formError" role="alert">{{ formError }}</p>
        <label>
          标签名称 *
          <input v-model="form.name" maxlength="32" required placeholder="例如：Spring Cloud">
        </label>
        <label>
          标签编码 *（小写字母、数字或连字符）
          <input v-model="form.code" maxlength="64" required placeholder="例如：spring-cloud">
        </label>
        <label>
          标签色标
          <select v-model="form.color">
            <option v-for="opt in COLOR_OPTIONS" :key="opt.value" :value="opt.value">{{ opt.label }}</option>
          </select>
        </label>
        <div class="actions">
          <button type="button" @click="formDialog?.close()">取消</button>
          <button type="submit" class="primary" :disabled="busy">{{ busy ? '保存中…' : '保存标签' }}</button>
        </div>
      </form>
    </dialog>

    <dialog ref="confirmDialog" class="confirm">
      <form @submit.prevent="executeDelete">
        <h2>{{ confirmBlocked ? '无法删除标签（引用拦截）' : '删除标签' }}</h2>
        <p v-if="targetTag && confirmBlocked">
          标签「{{ targetTag.name }}」当前被 {{ targetTag.postCount }} 篇文章引用，请先在对应文章中移除后再删除。
        </p>
        <p v-else-if="targetTag">
          确认永久删除标签「{{ targetTag.name }}」吗？
        </p>
        <div class="actions">
          <button ref="cancelConfirmBtn" type="button" @click="confirmDialog?.close()">
            {{ confirmBlocked ? '我知道了' : '取消' }}
          </button>
          <button v-if="!confirmBlocked" type="submit" class="danger" :disabled="busy">确认删除</button>
        </div>
      </form>
    </dialog>
  </section>
</template>
