<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { listCategories } from '../../../api/blog/category'
import { listTags } from '../../../api/blog/tag'
import { changePostStatus, deletePost, listPosts, togglePostPinned } from '../../../api/blog/post'
import type { CategoryView, PostStatus, PostSummaryView, StatusCounts, TagView } from '../../../types/blog'
import { hasPermission } from '../../../stores/workspace'
import { time as formatTime } from '../../../utils/date'
import '../../../assets/blog.css'

const route = useRoute()
const router = useRouter()

const canWrite = computed(() => hasPermission('blog.post.write'))
const canPublish = computed(() => hasPermission('blog.post.publish'))

const items = ref<PostSummaryView[]>([])
const total = ref(0)
const counts = ref<StatusCounts>({ ALL: 0, DRAFT: 0, PUBLISHED: 0, OFFLINE: 0 })
const categories = ref<CategoryView[]>([])
const tags = ref<TagView[]>([])
const loading = ref(false)
const busy = ref(false)
const error = ref('')
const feedback = ref('')

const initialStatus = (): '' | PostStatus => {
  const raw = typeof route.query.status === 'string' ? route.query.status : ''
  return raw === 'DRAFT' || raw === 'PUBLISHED' || raw === 'OFFLINE' ? raw : ''
}

const filter = reactive({
  keyword: '',
  status: initialStatus(),
  categoryId: typeof route.query.categoryId === 'string' ? route.query.categoryId : '',
  tagId: typeof route.query.tagId === 'string' ? route.query.tagId : '',
  pinnedOnly: route.query.pinnedOnly === 'true',
  page: 1,
  size: 10,
})

const confirmDialog = ref<HTMLDialogElement>()
const cancelBtn = ref<HTMLButtonElement>()
const pendingAction = ref<{ type: 'delete' | 'publish' | 'offline'; post: PostSummaryView } | null>(null)

const hasFilter = computed(() =>
  Boolean(filter.keyword.trim() || filter.status || filter.categoryId || filter.tagId || filter.pinnedOnly)
)
const totalPages = computed(() => Math.max(1, Math.ceil(total.value / filter.size)))

async function loadMeta() {
  try {
    if (hasPermission('blog.category.read')) categories.value = await listCategories()
  } catch { /* 无分类权限时保留空下拉 */ }
  try {
    if (hasPermission('blog.tag.read')) tags.value = await listTags()
  } catch { /* 无标签权限时保留空下拉 */ }
}

async function load() {
  loading.value = true
  error.value = ''
  try {
    const res = await listPosts({
      keyword: filter.keyword.trim() || undefined,
      status: filter.status || undefined,
      categoryId: filter.categoryId || undefined,
      tagId: filter.tagId || undefined,
      pinnedOnly: filter.pinnedOnly,
      page: filter.page,
      size: filter.size,
    })
    items.value = res.items
    total.value = res.total
    counts.value = res.counts
  } catch (e) {
    error.value = e instanceof Error ? e.message : '加载文章列表失败'
  } finally {
    loading.value = false
  }
}

function search() {
  filter.page = 1
  void load()
}

function setStatus(status: '' | PostStatus) {
  filter.status = status
  filter.page = 1
  void load()
}

function reset() {
  filter.keyword = ''
  filter.status = ''
  filter.categoryId = ''
  filter.tagId = ''
  filter.pinnedOnly = false
  filter.page = 1
  void load()
}

function goPage(p: number) {
  if (p < 1 || p > totalPages.value) return
  filter.page = p
  void load()
}

function openCreate() { void router.push({ name: 'blogPostNew' }) }
function openEdit(id: string) { void router.push({ name: 'blogPostEdit', params: { id } }) }
function openReader(id: string) { void router.push({ name: 'blogPostReader', params: { id } }) }

async function onTogglePin(post: PostSummaryView) {
  busy.value = true
  error.value = ''
  try {
    await togglePostPinned(post.id, !post.pinned, post.version)
    feedback.value = post.pinned ? `已取消置顶《${post.title}》` : `已置顶《${post.title}》`
    await load()
  } catch (e) {
    error.value = e instanceof Error ? e.message : '更新置顶状态失败'
  } finally {
    busy.value = false
  }
}

function askAction(type: 'delete' | 'publish' | 'offline', post: PostSummaryView) {
  pendingAction.value = { type, post }
  confirmDialog.value?.showModal()
  cancelBtn.value?.focus()
}

async function confirmExecute() {
  if (!pendingAction.value) return
  const { type, post } = pendingAction.value
  busy.value = true
  error.value = ''
  try {
    if (type === 'delete') {
      await deletePost(post.id, post.version)
      feedback.value = `已删除文章《${post.title}》`
    } else if (type === 'publish') {
      await changePostStatus(post.id, 'PUBLISHED', post.version)
      feedback.value = `已发布文章《${post.title}》`
    } else {
      await changePostStatus(post.id, 'OFFLINE', post.version)
      feedback.value = `已下架文章《${post.title}》`
    }
    confirmDialog.value?.close()
    await load()
  } catch (e) {
    error.value = e instanceof Error ? e.message : '操作失败'
    confirmDialog.value?.close()
  } finally {
    busy.value = false
  }
}

function statusMeta(status: PostStatus) {
  if (status === 'PUBLISHED') return { text: '已发布', cls: 'success' }
  if (status === 'DRAFT') return { text: '草稿', cls: 'neutral' }
  return { text: '已下架', cls: 'warning' }
}

function indentCat(cat: CategoryView) {
  return (cat.depth > 1 ? '\u3000'.repeat(cat.depth - 1) + '└ ' : '') + cat.name + (cat.enabled ? '' : '（已停用）')
}

onMounted(async () => {
  await Promise.all([loadMeta(), load()])
})
</script>

<template>
  <section class="screen blog-page">
    <div class="crumb">博客内容管理　/　文章管理</div>
    <div class="heading">
      <div>
        <h1>文章管理</h1>
        <p>管理 Markdown 博客文章的撰写、发布流转、置顶推荐与多级分类/标签检索。</p>
      </div>
      <button v-if="canWrite" type="button" class="primary" @click="openCreate">+ 新建文章</button>
    </div>

    <p v-if="error" role="alert">{{ error }}</p>
    <p v-if="feedback" role="status">{{ feedback }}</p>

    <form class="blog-panel blog-filters" @submit.prevent="search">
      <label class="grow-search">
        关键词
        <input v-model="filter.keyword" placeholder="按文章标题或摘要搜索">
      </label>
      <label>
        所属分类（含子级）
        <select v-model="filter.categoryId" @change="search">
          <option value="">全部分类</option>
          <option v-for="cat in categories" :key="cat.id" :value="cat.id">{{ indentCat(cat) }}</option>
        </select>
      </label>
      <label>
        标签
        <select v-model="filter.tagId" @change="search">
          <option value="">全部标签</option>
          <option v-for="tag in tags" :key="tag.id" :value="tag.id">{{ tag.name }}</option>
        </select>
      </label>
      <label>
        推荐筛选
        <select v-model="filter.pinnedOnly" @change="search">
          <option :value="false">全部文章</option>
          <option :value="true">仅看置顶</option>
        </select>
      </label>
      <button type="submit" :disabled="loading">查询</button>
      <button type="button" :disabled="!hasFilter" @click="reset">重置</button>
    </form>

    <div class="blog-panel">
      <div class="blog-tabs" role="tablist" aria-label="文章状态筛选">
        <button type="button" role="tab" :aria-pressed="filter.status === ''" @click="setStatus('')">
          全部 <span class="blog-count">{{ counts.ALL }}</span>
        </button>
        <button type="button" role="tab" :aria-pressed="filter.status === 'PUBLISHED'" @click="setStatus('PUBLISHED')">
          已发布 <span class="blog-count">{{ counts.PUBLISHED }}</span>
        </button>
        <button type="button" role="tab" :aria-pressed="filter.status === 'DRAFT'" @click="setStatus('DRAFT')">
          草稿 <span class="blog-count">{{ counts.DRAFT }}</span>
        </button>
        <button type="button" role="tab" :aria-pressed="filter.status === 'OFFLINE'" @click="setStatus('OFFLINE')">
          已下架 <span class="blog-count">{{ counts.OFFLINE }}</span>
        </button>
      </div>

      <div v-if="loading && !items.length" class="empty"><p>正在加载文章列表…</p></div>
      <div v-else-if="!items.length" class="empty">
        <p>{{ hasFilter ? '没有匹配当前筛选条件的文章' : '暂无博客文章，请点击“新建文章”开始撰写' }}</p>
        <button v-if="hasFilter" type="button" @click="reset">清空筛选</button>
      </div>
      <template v-else>
        <div class="table-wrap">
          <table>
            <thead>
              <tr>
                <th>文章信息</th>
                <th>分类</th>
                <th>标签</th>
                <th>状态</th>
                <th>作者 / 更新</th>
                <th>操作</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="post in items" :key="post.id">
                <td>
                  <div class="post-cell">
                    <img v-if="post.coverUrl" class="post-cover" :src="post.coverUrl" alt="封面">
                    <div v-else class="post-cover-empty">无图</div>
                    <div style="min-width:0">
                      <div class="inline">
                        <span v-if="post.pinned" class="blog-badge primary">置顶</span>
                        <button type="button" class="post-title-link" @click="openReader(post.id)">{{ post.title }}</button>
                      </div>
                      <small style="display:block;margin-top:2px">{{ post.summary || '暂无摘要' }}</small>
                    </div>
                  </div>
                </td>
                <td :title="post.categoryPath">
                  <span class="blog-badge neutral">{{ post.categoryName }}{{ post.categoryEnabled ? '' : '·停用' }}</span>
                  <small v-if="post.categoryPath !== post.categoryName" style="display:block;margin-top:2px">{{ post.categoryPath }}</small>
                </td>
                <td>
                  <div class="tag-wrap">
                    <span v-for="tag in post.tags.slice(0, 3)" :key="tag.id" class="blog-badge" :class="tag.color">
                      {{ tag.name }}
                    </span>
                    <span v-if="post.tags.length > 3" class="blog-badge neutral">+{{ post.tags.length - 3 }}</span>
                    <small v-if="!post.tags.length">—</small>
                  </div>
                </td>
                <td>
                  <span class="blog-badge dot" :class="statusMeta(post.status).cls">
                    {{ statusMeta(post.status).text }}
                  </span>
                </td>
                <td>
                  <div>{{ post.authorName }}</div>
                  <small>{{ formatTime(post.updatedAt) }}</small>
                </td>
                <td>
                  <div class="actions">
                    <button type="button" class="text" @click="openReader(post.id)">阅读</button>
                    <button v-if="canWrite" type="button" class="text" @click="openEdit(post.id)">编辑</button>
                    <button
                      v-if="canPublish && post.status === 'PUBLISHED'"
                      type="button"
                      class="text"
                      :disabled="busy"
                      @click="askAction('offline', post)"
                    >下架</button>
                    <button
                      v-else-if="canPublish"
                      type="button"
                      class="text"
                      :disabled="busy"
                      @click="askAction('publish', post)"
                    >发布</button>
                    <button v-if="canWrite" type="button" class="text" :disabled="busy" @click="onTogglePin(post)">
                      {{ post.pinned ? '取消置顶' : '置顶' }}
                    </button>
                    <button v-if="canWrite" type="button" class="text remove" :disabled="busy" @click="askAction('delete', post)">
                      删除
                    </button>
                  </div>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
        <footer style="padding:14px 22px;margin-top:0">
          <small>共 {{ total }} 篇文章 · 第 {{ filter.page }} / {{ totalPages }} 页</small>
          <div class="actions">
            <button type="button" :disabled="filter.page <= 1 || loading" @click="goPage(filter.page - 1)">上一页</button>
            <button type="button" :disabled="filter.page >= totalPages || loading" @click="goPage(filter.page + 1)">下一页</button>
          </div>
        </footer>
      </template>
    </div>

    <dialog ref="confirmDialog" class="confirm">
      <form @submit.prevent="confirmExecute">
        <h2 v-if="pendingAction?.type === 'delete'">删除文章</h2>
        <h2 v-else-if="pendingAction?.type === 'publish'">发布文章</h2>
        <h2 v-else>下架文章</h2>
        <p v-if="pendingAction?.type === 'delete'">
          确定永久删除《{{ pendingAction.post.title }}》吗？删除后将同步解除关联标签及 OSS 封面/正文图片引用。
        </p>
        <p v-else-if="pendingAction?.type === 'publish'">
          确定将《{{ pendingAction.post.title }}》状态变更为已发布吗？
        </p>
        <p v-else-if="pendingAction">
          确定下架《{{ pendingAction.post.title }}》吗？下架后可随时修订再发布。
        </p>
        <div class="actions">
          <button ref="cancelBtn" type="button" @click="confirmDialog?.close()">取消</button>
          <button
            type="submit"
            :class="pendingAction?.type === 'delete' ? 'danger' : 'primary'"
            :disabled="busy"
          >
            {{ pendingAction?.type === 'delete' ? '确认删除' : '确认' }}
          </button>
        </div>
      </form>
    </dialog>
  </section>
</template>
