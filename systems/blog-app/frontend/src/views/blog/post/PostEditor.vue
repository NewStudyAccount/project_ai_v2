<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { onBeforeRouteLeave, useRoute, useRouter } from 'vue-router'
import { MdCatalog, MdEditor } from 'md-editor-v3'
import 'md-editor-v3/lib/style.css'
import { listCategories } from '../../../api/blog/category'
import { createTag, listTags } from '../../../api/blog/tag'
import { createPost, getPostDetail, stageBlogMedia, updatePost } from '../../../api/blog/post'
import { listFiles } from '../../../api/oss/file'
import type { CategoryView, PostStatus, TagColor, TagView } from '../../../types/blog'
import type { Asset } from '../../../types/oss/file'
import { hasPermission } from '../../../stores/workspace'
import '../../../assets/blog.css'

const route = useRoute()
const router = useRouter()

const editorId = 'blog-post-md-editor'
const scrollElement = typeof document !== 'undefined' ? document.documentElement : undefined

const canPublish = computed(() => hasPermission('blog.post.publish'))
const canCreateTag = computed(() => hasPermission('blog.tag.write'))
const canBrowseOss = computed(() => hasPermission('oss.file.read'))

const postId = ref<string | null>(typeof route.params.id === 'string' ? route.params.id : null)
const version = ref<string | null>(null)
const status = ref<PostStatus>('DRAFT')
const categories = ref<CategoryView[]>([])
const tags = ref<TagView[]>([])

const loading = ref(false)
const saving = ref(false)
const dirty = ref(false)
const showToc = ref(true)
const error = ref('')
const feedback = ref('')

const form = reactive({
  title: '',
  summary: '',
  contentMd: '# 新文章标题\n\n在此使用 Markdown 编写正文内容。\n',
  categoryId: '',
  tagIds: [] as string[],
  coverFileId: null as string | null,
  coverUrl: null as string | null,
  contentFileIds: [] as string[],
  pinned: false,
})

// Quick tag dialog
const tagDialog = ref<HTMLDialogElement>()
const tagForm = reactive({ name: '', code: '', color: 'primary' as TagColor })
const tagError = ref('')
const tagBusy = ref(false)

// OSS picker dialog
const ossDialog = ref<HTMLDialogElement>()
const ossTarget = ref<'cover' | 'content'>('cover')
const ossFiles = ref<Asset[]>([])
const ossLoading = ref(false)
const coverInput = ref<HTMLInputElement>()

const selectedCategory = computed(() => categories.value.find(c => c.id === form.categoryId) ?? null)
const availableCategories = computed(() =>
  categories.value.filter(c => c.enabled || c.id === form.categoryId)
)

const readingStats = computed(() => {
  const plain = form.contentMd.replace(/```[\s\S]*?```/g, ' ').replace(/[#>*`~\-\[\]()]/g, ' ').trim()
  const chars = plain.replace(/\s+/g, '').length
  return { chars, mins: Math.max(1, Math.ceil(chars / 380)) }
})

function markDirty() { dirty.value = true }

function indentCat(cat: CategoryView) {
  const prefix = cat.depth > 1 ? '\u3000'.repeat(cat.depth - 1) + '└ ' : ''
  return prefix + cat.name + (cat.enabled ? '' : '（已停用·仅历史回显）')
}

async function init() {
  loading.value = true
  error.value = ''
  try {
    const [cats, tagList] = await Promise.all([
      hasPermission('blog.category.read') ? listCategories() : Promise.resolve([]),
      hasPermission('blog.tag.read') ? listTags() : Promise.resolve([]),
    ])
    categories.value = cats
    tags.value = tagList

    if (postId.value) {
      const detail = await getPostDetail(postId.value)
      version.value = detail.version
      status.value = detail.status
      form.title = detail.title
      form.summary = detail.summary
      form.contentMd = detail.contentMd
      form.categoryId = detail.categoryId
      form.tagIds = detail.tags.map(t => t.id)
      form.coverFileId = detail.coverFileId
      form.coverUrl = detail.coverUrl
      form.contentFileIds = [...detail.contentFileIds]
      form.pinned = detail.pinned
    } else {
      const firstEnabled = cats.find(c => c.enabled)
      if (firstEnabled) form.categoryId = firstEnabled.id
    }
    dirty.value = false
  } catch (e) {
    error.value = e instanceof Error ? e.message : '加载编辑器数据失败'
  } finally {
    loading.value = false
  }
}

function toggleTag(id: string) {
  const idx = form.tagIds.indexOf(id)
  if (idx >= 0) {
    form.tagIds.splice(idx, 1)
  } else {
    if (form.tagIds.length >= 5) {
      error.value = '每篇文章最多关联 5 个标签'
      return
    }
    form.tagIds.push(id)
  }
  dirty.value = true
}

async function handleUploadImg(files: File[], callback: (urls: string[]) => void) {
  error.value = ''
  const urls: string[] = []
  try {
    for (const file of files) {
      const staged = await stageBlogMedia(file)
      if (!form.contentFileIds.includes(staged.id)) {
        form.contentFileIds.push(staged.id)
      }
      urls.push(staged.url)
    }
    callback(urls)
    dirty.value = true
    feedback.value = `已暂存 ${urls.length} 张图片至 OSS，保存文章时自动绑定引用`
  } catch (e) {
    error.value = e instanceof Error ? e.message : '上传图片到 OSS 失败'
    callback([])
  }
}

async function handleCoverFileChange(ev: Event) {
  const input = ev.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (!file) return
  error.value = ''
  try {
    const staged = await stageBlogMedia(file)
    form.coverFileId = staged.id
    form.coverUrl = staged.url
    dirty.value = true
    feedback.value = '封面图已暂存至 OSS，保存文章后正式绑定引用'
  } catch (e) {
    error.value = e instanceof Error ? e.message : '上传封面图失败'
  }
}

function removeCover() {
  form.coverFileId = null
  form.coverUrl = null
  dirty.value = true
}

async function openOssPicker(target: 'cover' | 'content') {
  ossTarget.value = target
  ossDialog.value?.showModal()
  if (!canBrowseOss.value) return
  ossLoading.value = true
  try {
    const res = await listFiles({ fileType: 'IMAGE', limit: 24 })
    ossFiles.value = res.items
  } catch (e) {
    error.value = e instanceof Error ? e.message : '读取 OSS 图片列表失败'
  } finally {
    ossLoading.value = false
  }
}

function pickOssAsset(asset: Asset) {
  if (ossTarget.value === 'cover') {
    form.coverFileId = asset.id
    form.coverUrl = asset.url
    feedback.value = `已选用封面图：${asset.originalName}`
  } else {
    if (!form.contentFileIds.includes(asset.id)) form.contentFileIds.push(asset.id)
    form.contentMd = `${form.contentMd}\n\n![${asset.originalName}](${asset.url})\n`
    feedback.value = `已插入 OSS 图片：${asset.originalName}`
  }
  dirty.value = true
  ossDialog.value?.close()
}

function openQuickTag() {
  tagForm.name = ''
  tagForm.code = ''
  tagForm.color = 'primary'
  tagError.value = ''
  tagDialog.value?.showModal()
}

async function submitQuickTag() {
  tagError.value = ''
  const name = tagForm.name.trim()
  const code = tagForm.code.trim().toLowerCase()
  if (!name) { tagError.value = '请输入标签名称'; return }
  if (!/^[a-z0-9][a-z0-9-]{0,63}$/.test(code)) { tagError.value = '标签编码不合法'; return }
  tagBusy.value = true
  try {
    const created = await createTag({ name, code, color: tagForm.color })
    tags.value.unshift(created)
    if (form.tagIds.length < 5) {
      form.tagIds.push(created.id)
      dirty.value = true
    }
    tagDialog.value?.close()
  } catch (e) {
    tagError.value = e instanceof Error ? e.message : '创建标签失败'
  } finally {
    tagBusy.value = false
  }
}

async function save(publish: boolean) {
  error.value = ''
  feedback.value = ''
  const title = form.title.trim()
  if (!title) { error.value = '请输入文章标题'; return }
  if (!form.categoryId) { error.value = '请选择所属分类'; return }
  if (publish && !canPublish.value) { error.value = '当前账号无文章发布权限'; return }

  saving.value = true
  try {
    const payload = {
      title,
      summary: form.summary.trim() || null,
      contentMd: form.contentMd,
      categoryId: form.categoryId,
      tagIds: [...form.tagIds],
      coverFileId: form.coverFileId,
      contentFileIds: [...form.contentFileIds],
      pinned: form.pinned,
      publish,
    }
    const saved = postId.value && version.value
      ? await updatePost(postId.value, { ...payload, version: version.value })
      : await createPost(payload)

    postId.value = saved.id
    version.value = saved.version
    status.value = saved.status
    form.summary = saved.summary
    form.coverFileId = saved.coverFileId
    form.coverUrl = saved.coverUrl
    form.contentFileIds = [...saved.contentFileIds]
    dirty.value = false
    feedback.value = publish ? '文章已保存并发布' : '文章已保存'

    if (route.name === 'blogPostNew') {
      await router.replace({ name: 'blogPostEdit', params: { id: saved.id } })
    }
  } catch (e) {
    error.value = e instanceof Error ? e.message : '保存文章失败'
  } finally {
    saving.value = false
  }
}

function goBack() { void router.push({ name: 'blogPost' }) }
function goReader() {
  if (!postId.value) return
  void router.push({ name: 'blogPostReader', params: { id: postId.value } })
}

onBeforeRouteLeave(() => {
  if (dirty.value && !window.confirm('当前文章有未保存的改动，确认放弃并离开编辑器吗？')) {
    return false
  }
  return true
})

onMounted(() => { void init() })
</script>

<template>
  <section class="screen blog-page">
    <div class="editor-topbar">
      <div class="actions">
        <button type="button" @click="goBack">← 返回列表</button>
        <strong>{{ postId ? '编辑文章' : '新建文章' }}</strong>
        <span class="blog-badge dot" :class="status === 'PUBLISHED' ? 'success' : status === 'OFFLINE' ? 'warning' : 'neutral'">
          {{ status === 'PUBLISHED' ? '已发布' : status === 'OFFLINE' ? '已下架' : '草稿' }}
        </span>
        <span v-if="version" class="blog-badge neutral">v{{ version }}</span>
        <small>{{ readingStats.chars }} 字 · 预计阅读 {{ readingStats.mins }} 分钟</small>
      </div>
      <div class="actions">
        <button type="button" @click="showToc = !showToc">{{ showToc ? '隐藏目录' : '显示目录' }}</button>
        <button v-if="postId && !dirty" type="button" @click="goReader">阅读预览</button>
        <button type="button" :disabled="saving || loading" @click="save(false)">
          {{ saving ? '保存中…' : (postId ? '保存修改' : '存为草稿') }}
        </button>
        <button v-if="canPublish" type="button" class="primary" :disabled="saving || loading" @click="save(true)">
          {{ status === 'PUBLISHED' ? '保存并更新发布' : '保存并发布' }}
        </button>
      </div>
    </div>

    <p v-if="error" role="alert">{{ error }}</p>
    <p v-if="feedback" role="status">{{ feedback }}</p>

    <div v-if="selectedCategory && !selectedCategory.enabled" class="blog-notice warn">
      当前关联分类「{{ selectedCategory.path }}」已停用。保留原分类仍可保存；如需调整请改选其他启用分类。
    </div>

    <div class="blog-panel meta-grid">
      <label class="meta-span-2">
        文章标题 *
        <input v-model="form.title" maxlength="120" placeholder="请输入清晰的文章标题" @input="markDirty">
      </label>
      <label>
        所属分类 *
        <select v-model="form.categoryId" @change="markDirty">
          <option value="">请选择分类</option>
          <option v-for="cat in availableCategories" :key="cat.id" :value="cat.id">{{ indentCat(cat) }}</option>
        </select>
      </label>

      <div class="meta-span-2" style="display:grid;gap:7px">
        <div class="heading" style="margin-bottom:0">
          <span style="color:var(--ui-secondary)">文章标签（最多 5 个）</span>
          <button v-if="canCreateTag" type="button" class="text" @click="openQuickTag">+ 快速新建标签</button>
        </div>
        <div class="tag-picker">
          <button
            v-for="tag in tags"
            :key="tag.id"
            type="button"
            class="tag-chip"
            :class="form.tagIds.includes(tag.id) ? 'picked' : 'unpicked'"
            @click="toggleTag(tag.id)"
          >
            {{ form.tagIds.includes(tag.id) ? '✓ ' : '+ ' }}{{ tag.name }}
          </button>
          <small v-if="!tags.length">暂无标签</small>
        </div>
      </div>

      <label>
        推荐设置
        <span class="inline" style="min-height:36px">
          <input v-model="form.pinned" type="checkbox" @change="markDirty">
          设为置顶推荐文章
        </span>
      </label>

      <label class="meta-span-2">
        文章摘要（留空时保存自动截取正文前 120 字）
        <input v-model="form.summary" maxlength="300" placeholder="用于列表卡片展示的文章简介" @input="markDirty">
      </label>

      <div style="display:grid;gap:7px">
        <span style="color:var(--ui-secondary)">封面图（对接 OSS）</span>
        <div class="cover-box">
          <img v-if="form.coverUrl" :src="form.coverUrl" alt="封面预览">
          <div style="flex:1;min-width:0">
            <small v-if="form.coverFileId" style="display:block">OSS ID: {{ form.coverFileId }}</small>
            <small v-else>暂未设置封面图</small>
            <div class="actions" style="margin-top:6px">
              <input ref="coverInput" type="file" accept="image/*" hidden @change="handleCoverFileChange">
              <button type="button" @click="coverInput?.click()">上传</button>
              <button v-if="canBrowseOss" type="button" @click="openOssPicker('cover')">从 OSS 选图</button>
              <button v-if="form.coverFileId" type="button" class="text remove" @click="removeCover">移除</button>
            </div>
          </div>
        </div>
      </div>
    </div>

    <div class="editor-md-wrap" :class="{ 'no-toc': !showToc }">
      <div class="blog-panel" style="overflow:hidden">
        <div v-if="canBrowseOss" class="heading" style="padding:10px 16px;margin:0;border-bottom:1px solid var(--ui-divider)">
          <small>支持拖拽/粘贴上传图片至 OSS 临时暂存区，保存文章时自动绑定引用。</small>
          <button type="button" class="text" @click="openOssPicker('content')">从 OSS 图库插图</button>
        </div>
        <MdEditor
          v-model="form.contentMd"
          :id="editorId"
          language="zh-CN"
          :preview="true"
          style="min-height: 540px"
          @onChange="markDirty"
          @onUploadImg="handleUploadImg"
        />
      </div>
      <aside v-if="showToc" class="blog-panel toc-panel" style="position:sticky;background:var(--ui-surface);color:var(--ui-text);left:auto;width:auto;bottom:auto;z-index:1">
        <h3>目录大纲</h3>
        <MdCatalog :editorId="editorId" :scrollElement="scrollElement" />
      </aside>
    </div>

    <dialog ref="tagDialog" class="confirm">
      <form @submit.prevent="submitQuickTag">
        <h2>快速新建标签</h2>
        <p v-if="tagError" role="alert">{{ tagError }}</p>
        <label>标签名称 *<input v-model="tagForm.name" maxlength="32" required></label>
        <label>标签编码 *<input v-model="tagForm.code" maxlength="64" required placeholder="例如：vue-3"></label>
        <label>色标
          <select v-model="tagForm.color">
            <option value="primary">靛蓝</option>
            <option value="info">信息蓝</option>
            <option value="success">青绿</option>
            <option value="warning">琥珀</option>
            <option value="neutral">中性灰</option>
          </select>
        </label>
        <div class="actions">
          <button type="button" @click="tagDialog?.close()">取消</button>
          <button type="submit" class="primary" :disabled="tagBusy">创建并选中</button>
        </div>
      </form>
    </dialog>

    <dialog ref="ossDialog" class="confirm" style="width:min(640px,94vw)">
      <form @submit.prevent>
        <div class="heading" style="margin-bottom:0">
          <h2>{{ ossTarget === 'cover' ? '从 OSS 选择封面图' : '从 OSS 插入文内图片' }}</h2>
          <button type="button" class="text" @click="ossDialog?.close()">关闭</button>
        </div>
        <p v-if="ossLoading">正在加载 OSS 图片列表…</p>
        <p v-else-if="!ossFiles.length">OSS 中暂无可选图片，可先通过上方“上传”按钮上传。</p>
        <div v-else class="oss-picker-grid">
          <button v-for="asset in ossFiles" :key="asset.id" type="button" class="oss-picker-card" @click="pickOssAsset(asset)">
            <img :src="asset.url" :alt="asset.originalName">
            <div class="meta">
              <div style="overflow:hidden;text-overflow:ellipsis;white-space:nowrap">{{ asset.originalName }}</div>
            </div>
          </button>
        </div>
      </form>
    </dialog>
  </section>
</template>
