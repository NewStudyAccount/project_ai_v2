<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { MdCatalog, MdPreview } from 'md-editor-v3'
import 'md-editor-v3/lib/preview.css'
import { changePostStatus, getPostDetail } from '../../../api/blog/post'
import type { PostDetailView, PostStatus } from '../../../types/blog'
import { hasPermission } from '../../../stores/workspace'
import { time as formatTime } from '../../../utils/date'
import '../../../assets/blog.css'

const route = useRoute()
const router = useRouter()

const previewId = 'blog-post-md-preview'
const scrollElement = typeof document !== 'undefined' ? document.documentElement : undefined

const canWrite = computed(() => hasPermission('blog.post.write'))
const canPublish = computed(() => hasPermission('blog.post.publish'))

const post = ref<PostDetailView | null>(null)
const loading = ref(false)
const busy = ref(false)
const error = ref('')
const feedback = ref('')

const stats = computed(() => {
  const plain = (post.value?.contentMd ?? '').replace(/```[\s\S]*?```/g, ' ').replace(/[#>*`~\-\[\]()]/g, ' ').trim()
  const chars = plain.replace(/\s+/g, '').length
  return { chars, mins: Math.max(1, Math.ceil(chars / 380)) }
})

async function load() {
  const id = typeof route.params.id === 'string' ? route.params.id : ''
  if (!id) return
  loading.value = true
  error.value = ''
  try {
    post.value = await getPostDetail(id)
  } catch (e) {
    error.value = e instanceof Error ? e.message : '加载文章详情失败'
  } finally {
    loading.value = false
  }
}

async function onChangeStatus(target: PostStatus) {
  if (!post.value) return
  busy.value = true
  error.value = ''
  try {
    post.value = await changePostStatus(post.value.id, target, post.value.version)
    feedback.value = target === 'PUBLISHED' ? '文章已发布' : '文章已下架'
  } catch (e) {
    error.value = e instanceof Error ? e.message : '变更状态失败'
  } finally {
    busy.value = false
  }
}

function goList() { void router.push({ name: 'blogPost' }) }
function goEdit() {
  if (post.value) void router.push({ name: 'blogPostEdit', params: { id: post.value.id } })
}

onMounted(() => { void load() })
</script>

<template>
  <section class="screen blog-page">
    <div class="crumb">博客内容管理　/　文章管理　/　文章阅读</div>
    <div class="heading">
      <div class="actions">
        <button type="button" @click="goList">← 返回文章列表</button>
        <span
          v-if="post"
          class="blog-badge dot"
          :class="post.status === 'PUBLISHED' ? 'success' : post.status === 'OFFLINE' ? 'warning' : 'neutral'"
        >
          {{ post.status === 'PUBLISHED' ? '已发布' : post.status === 'OFFLINE' ? '已下架' : '草稿' }}
        </span>
        <span v-if="post?.pinned" class="blog-badge primary">置顶推荐</span>
      </div>
      <div v-if="post" class="actions">
        <button v-if="canWrite" type="button" @click="goEdit">编辑文章</button>
        <button
          v-if="canPublish && post.status === 'PUBLISHED'"
          type="button"
          :disabled="busy"
          @click="onChangeStatus('OFFLINE')"
        >下架文章</button>
        <button
          v-else-if="canPublish"
          type="button"
          class="primary"
          :disabled="busy"
          @click="onChangeStatus('PUBLISHED')"
        >立即发布</button>
      </div>
    </div>

    <p v-if="error" role="alert">{{ error }}</p>
    <p v-if="feedback" role="status">{{ feedback }}</p>

    <div v-if="loading && !post" class="blog-panel empty"><p>正在加载文章内容…</p></div>
    <div v-else-if="post" class="reader-layout">
      <article class="blog-panel reader-main">
        <img v-if="post.coverUrl" class="reader-cover" :src="post.coverUrl" alt="文章封面">
        <h1>{{ post.title }}</h1>
        <div class="reader-meta">
          <span>作者：<strong>{{ post.authorName }}</strong></span>
          <span>分类：<strong>{{ post.categoryPath }}</strong></span>
          <span>字数：{{ stats.chars }}（约 {{ stats.mins }} 分钟）</span>
          <span>更新：{{ formatTime(post.updatedAt) }}</span>
          <span>ID: {{ post.id }} · v{{ post.version }}</span>
        </div>
        <div v-if="post.tags.length" class="tag-wrap" style="margin-bottom:18px">
          <span v-for="tag in post.tags" :key="tag.id" class="blog-badge" :class="tag.color">
            # {{ tag.name }}
          </span>
        </div>
        <MdPreview :id="previewId" :modelValue="post.contentMd" language="zh-CN" />
      </article>

      <div class="reader-side">
        <div class="blog-panel" style="padding:16px">
          <h3 style="margin:0 0 10px;font-size:14px">目录大纲</h3>
          <MdCatalog :editorId="previewId" :scrollElement="scrollElement" />
        </div>
        <div class="blog-panel" style="padding:16px">
          <h3 style="margin:0 0 10px;font-size:14px">OSS 关联附件（{{ post.media.length }}）</h3>
          <div v-if="post.media.length">
            <div v-for="item in post.media" :key="item.id + '-' + item.role" class="media-item">
              <div class="heading" style="margin:0">
                <a :href="item.url" target="_blank" rel="noopener noreferrer">{{ item.originalName }}</a>
                <span class="blog-badge info">{{ item.role === 'cover' ? '封面图' : '文内插图' }}</span>
              </div>
              <small>ID: {{ item.id }}</small>
            </div>
          </div>
          <small v-else>本文暂无关联 OSS 文件</small>
        </div>
      </div>
    </div>
  </section>
</template>
