<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElSkeleton } from 'element-plus'
import { getBlogDashboard } from '../../api/blog/dashboard'
import type { DashboardTrendPoint, DashboardView } from '../../types/blog'
import { pages, pathFor } from '../../router/pages'
import { profile } from '../../stores/session'
import { context, hasPermission, hasRole, navigation } from '../../stores/workspace'
import { words } from '../../utils/system/display'

const router = useRouter()

const canReadBlog = computed(() => hasPermission('blog.post.read'))
const canWritePost = computed(() => hasPermission('blog.post.write'))
const canReadCategory = computed(() => hasPermission('blog.category.read'))

const roleLabels = computed(() => {
  if (!context.value) return []
  const list = [hasRole('ADMIN') ? words.ADMIN : words.DEFAULT]
  const extra = context.value.roles.filter(code => !['DEFAULT', 'ADMIN'].includes(code))
  return [...list, ...extra]
})

const fallbackEntries = computed(() =>
  navigation.value
    .filter(item => item.routeKey && item.routeKey !== 'home')
    .map(item => ({
      id: item.id,
      name: item.name,
      routeKey: item.routeKey,
      to: pathFor(item.routeKey),
      help: pages.find(p => p.key === item.routeKey)?.help || '点击进入该模块',
    }))
)

const dashboard = ref<DashboardView | null>(null)
const loading = ref(false)
const error = ref('')
const range = ref<'30d' | '6m'>('6m')
const hoverIdx = ref<number | null>(null)
const donutHover = ref<'PUBLISHED' | 'DRAFT' | 'OFFLINE' | null>(null)

async function loadDashboard() {
  if (!canReadBlog.value) return
  loading.value = true
  error.value = ''
  try {
    dashboard.value = await getBlogDashboard()
  } catch (e) {
    error.value = e instanceof Error ? e.message : '加载博客统计数据失败'
  } finally {
    loading.value = false
  }
}

onMounted(() => {
  if (canReadBlog.value) void loadDashboard()
})

const summary = computed(() => dashboard.value?.summary ?? {
  totalPosts: 0,
  publishedPosts: 0,
  draftPosts: 0,
  offlinePosts: 0,
  pinnedPosts: 0,
  enabledCategories: 0,
  totalCategories: 0,
  totalTags: 0,
  avgTagsPerPost: 0,
  newPosts30d: 0,
  newPosts6m: 0,
})

const health = computed(() => dashboard.value?.health ?? {
  withCoverCount: 0,
  untaggedCount: 0,
  disabledCategoryPostCount: 0,
  pinnedCount: 0,
})

const rangeLabel = computed(() => (range.value === '30d' ? '近 30 天' : '近 6 个月'))
const rangeNewCount = computed(() => (range.value === '30d' ? summary.value.newPosts30d : summary.value.newPosts6m))
const trendPoints = computed<DashboardTrendPoint[]>(() =>
  dashboard.value ? (range.value === '30d' ? dashboard.value.trends.last30d : dashboard.value.trends.last6m) : []
)

function pct(part: number, total: number) {
  if (!total) return '0.0'
  return ((part / total) * 100).toFixed(1)
}

// SVG 趋势图坐标计算
const CHART_W = 620
const CHART_H = 228
const PAD_L = 34
const PAD_R = 18
const PAD_T = 18
const PAD_B = 30
const INNER_W = CHART_W - PAD_L - PAD_R
const INNER_H = CHART_H - PAD_T - PAD_B

const trendScale = computed(() => {
  const pts = trendPoints.value
  const maxVal = Math.max(4, ...pts.flatMap(p => [p.created, p.published]))
  const stepMax = Math.ceil(maxVal / 4) * 4
  const xAt = (i: number) => PAD_L + (pts.length > 1 ? (INNER_W * i) / (pts.length - 1) : INNER_W / 2)
  const yAt = (v: number) => PAD_T + INNER_H - (INNER_H * v) / stepMax

  const grid = [0, 1, 2, 3, 4].map(n => {
    const val = (stepMax / 4) * n
    return { val, y: yAt(val), dashed: n !== 0 }
  })

  const pubCoords = pts.map((p, i) => ({ x: xAt(i), y: yAt(p.published) }))
  const crtCoords = pts.map((p, i) => ({ x: xAt(i), y: yAt(p.created) }))
  const toLine = (coords: { x: number; y: number }[]) =>
    coords.map((c, i) => `${i === 0 ? 'M' : 'L'}${c.x.toFixed(1)},${c.y.toFixed(1)}`).join(' ')

  const pubPath = toLine(pubCoords)
  const crtPath = toLine(crtCoords)
  const areaPath = pubCoords.length
    ? `${pubPath} L${pubCoords[pubCoords.length - 1].x.toFixed(1)},${(PAD_T + INNER_H).toFixed(1)} L${pubCoords[0].x.toFixed(1)},${(PAD_T + INNER_H).toFixed(1)} Z`
    : ''

  const hitWidth = pts.length ? INNER_W / pts.length : INNER_W

  return { grid, pubCoords, crtCoords, pubPath, crtPath, areaPath, hitWidth, xAt }
})

const hoverPoint = computed(() => (hoverIdx.value === null ? null : trendPoints.value[hoverIdx.value] ?? null))
const tipLeftPercent = computed(() => {
  if (hoverIdx.value === null || !trendPoints.value.length) return 50
  const raw = 6 + (88 * hoverIdx.value) / Math.max(1, trendPoints.value.length - 1)
  return Math.min(86, Math.max(14, raw))
})

// SVG 状态环形图
const DONUT_R = 64
const DONUT_CIRC = 2 * Math.PI * DONUT_R

const donutItems = computed(() => [
  {
    key: 'PUBLISHED' as const,
    label: '已发布',
    count: summary.value.publishedPosts,
    color: 'var(--ui-success)',
    query: { status: 'PUBLISHED' },
  },
  {
    key: 'DRAFT' as const,
    label: '草稿',
    count: summary.value.draftPosts,
    color: 'var(--ui-primary)',
    query: { status: 'DRAFT' },
  },
  {
    key: 'OFFLINE' as const,
    label: '已下架',
    count: summary.value.offlinePosts,
    color: 'var(--ui-warning)',
    query: { status: 'OFFLINE' },
  },
])

const donutArcs = computed(() => {
  const total = summary.value.totalPosts
  if (!total) return []
  let offset = 0
  return donutItems.value
    .filter(item => item.count > 0)
    .map(item => {
      const len = (item.count / total) * DONUT_CIRC
      const arc = {
        key: item.key,
        color: item.color,
        dashArray: `${Math.max(0, len - 2)} ${DONUT_CIRC}`,
        dashOffset: -offset,
        query: item.query,
      }
      offset += len
      return arc
    })
})

const maxCatCount = computed(() => Math.max(1, ...(dashboard.value?.topCategories.map(c => c.count) ?? [1])))
const maxAuthorCount = computed(() =>
  Math.max(1, ...(dashboard.value?.topAuthors.map(a => a.published + a.draft + a.offline) ?? [1]))
)

function initialChar(name: string) {
  const clean = name.trim()
  return clean ? clean.slice(0, 1).toUpperCase() : '作'
}

function goPosts(query?: Record<string, string>) {
  void router.push({ name: 'blogPost', query })
}

function goCreatePost() {
  void router.push({ name: 'blogPostNew' })
}

function goCategories() {
  if (canReadCategory.value) void router.push({ name: 'blogCategory' })
  else goPosts()
}
</script>

<template>
  <section v-if="context" class="screen dash-page">
    <header class="dash-head">
      <div class="head-left">
        <div class="head-title-row">
          <h1>{{ canReadBlog ? '博客数据概览' : `你好，${profile}` }}</h1>
          <span v-for="role in roleLabels" :key="role" class="dash-badge primary">{{ role }}</span>
        </div>
        <p>{{ canReadBlog ? '实时聚合博客内容规模、产出趋势与结构健康度。' : '从下方进入你有权访问的系统与对象存储功能。' }}</p>
      </div>
      <div class="head-actions">
        <div v-if="canReadBlog" class="range-tabs" role="group" aria-label="统计周期">
          <button type="button" :aria-pressed="range === '30d'" @click="range = '30d'; hoverIdx = null">近 30 天</button>
          <button type="button" :aria-pressed="range === '6m'" @click="range = '6m'; hoverIdx = null">近 6 个月</button>
        </div>
        <button v-if="canWritePost" type="button" class="primary" @click="goCreatePost">
          <svg class="ic" viewBox="0 0 24 24" aria-hidden="true"><path d="M12 5v14M5 12h14" /></svg>
          写新文章
        </button>
      </div>
    </header>

    <!-- 无博客查看权限时，降级为规范功能入口卡片 -->
    <section v-if="!canReadBlog" class="fallback-grid" aria-label="可用功能">
      <RouterLink v-for="item in fallbackEntries" :key="item.id" :to="item.to" class="entry-card">
        <div class="entry-text">
          <strong>{{ item.name }}</strong>
          <small>{{ item.help }}</small>
        </div>
        <span class="entry-go" aria-hidden="true">→</span>
      </RouterLink>
    </section>

    <template v-else>
      <p v-if="error" role="alert">
        {{ error }}
        <button type="button" class="text" @click="loadDashboard">重试</button>
      </p>

      <div v-if="loading && !dashboard" class="dash-panel" style="padding:24px">
        <ElSkeleton :throttle="200" :rows="6" />
      </div>

      <template v-else>
        <!-- Row 1: 4 Orthogonal KPI Cards -->
        <section class="kpi-grid" aria-label="核心内容指标">
          <button type="button" class="kpi-card" @click="goPosts()">
            <div class="kpi-top">
              <span class="kpi-label">文章总量</span>
              <span class="kpi-icon primary" aria-hidden="true">
                <svg class="ic" viewBox="0 0 24 24"><path d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8zM14 2v6h6M8 13h8M8 17h5M8 9h2" /></svg>
              </span>
            </div>
            <div class="kpi-val">
              <span class="kpi-num">{{ summary.totalPosts }}</span>
              <span class="kpi-delta" :class="{ neutral: !rangeNewCount }">{{ rangeLabel }} +{{ rangeNewCount }}</span>
            </div>
            <div class="kpi-foot"><span>进入文章管理</span><span aria-hidden="true">→</span></div>
          </button>

          <button type="button" class="kpi-card" @click="goPosts({ status: 'PUBLISHED' })">
            <div class="kpi-top">
              <span class="kpi-label">已发布文章</span>
              <span class="kpi-icon success" aria-hidden="true">
                <svg class="ic" viewBox="0 0 24 24"><path d="M20 6 9 17l-5-5" /></svg>
              </span>
            </div>
            <div class="kpi-val">
              <span class="kpi-num">{{ summary.publishedPosts }}</span>
              <span class="kpi-sub-num">/ {{ pct(summary.publishedPosts, summary.totalPosts) }}%</span>
            </div>
            <div class="kpi-foot"><span>当前置顶推荐 {{ summary.pinnedPosts }} 篇</span><span aria-hidden="true">→</span></div>
          </button>

          <button type="button" class="kpi-card" @click="goPosts({ status: 'DRAFT' })">
            <div class="kpi-top">
              <span class="kpi-label">待处理草稿</span>
              <span class="kpi-icon warning" aria-hidden="true">
                <svg class="ic" viewBox="0 0 24 24"><path d="M12 20h9M16.5 3.5a2.1 2.1 0 0 1 3 3L7 19l-4 1 1-4z" /></svg>
              </span>
            </div>
            <div class="kpi-val">
              <span class="kpi-num">{{ summary.draftPosts }}</span>
            </div>
            <div class="kpi-foot"><span>另有 {{ summary.offlinePosts }} 篇已下架</span><span aria-hidden="true">→</span></div>
          </button>

          <button type="button" class="kpi-card" @click="goCategories">
            <div class="kpi-top">
              <span class="kpi-label">启用分类 / 标签</span>
              <span class="kpi-icon info" aria-hidden="true">
                <svg class="ic" viewBox="0 0 24 24"><path d="M12 2 2 7l10 5 10-5-10-5zM2 17l10 5 10-5M2 12l10 5 10-5" /></svg>
              </span>
            </div>
            <div class="kpi-val">
              <span class="kpi-num">{{ summary.enabledCategories }} <span class="kpi-sub-num">/ {{ summary.totalTags }}</span></span>
            </div>
            <div class="kpi-foot">
              <span>篇均标签 {{ summary.avgTagsPerPost }} 个 · 停用 {{ Math.max(0, summary.totalCategories - summary.enabledCategories) }} 类</span>
              <span aria-hidden="true">→</span>
            </div>
          </button>
        </section>

        <!-- Row 2: Trend + Donut -->
        <section class="charts-row">
          <article class="dash-panel" aria-label="内容产出趋势">
            <div class="panel-head">
              <div class="panel-head-left">
                <h2>内容产出趋势</h2>
                <small>{{ rangeLabel }}文章新建与发布节奏（UTC）</small>
              </div>
              <div class="legend-inline">
                <span><i class="swatch" style="background:var(--ui-primary)" />发布文章</span>
                <span><i class="swatch" style="background:var(--ui-violet)" />新建文章</span>
              </div>
            </div>
            <div class="panel-body">
              <div class="trend-wrap" @mouseleave="hoverIdx = null">
                <svg class="trend-svg" :viewBox="`0 0 ${CHART_W} ${CHART_H}`" role="img" aria-label="文章新建与发布趋势图">
                  <defs>
                    <linearGradient id="blogPubAreaGrad" x1="0" y1="0" x2="0" y2="1">
                      <stop offset="0%" stop-color="var(--ui-primary)" stop-opacity="0.22" />
                      <stop offset="100%" stop-color="var(--ui-primary)" stop-opacity="0.01" />
                    </linearGradient>
                  </defs>
                  <g v-for="g in trendScale.grid" :key="g.val">
                    <line
                      :x1="PAD_L" :y1="g.y" :x2="CHART_W - PAD_R" :y2="g.y"
                      stroke="var(--ui-divider)" :stroke-dasharray="g.dashed ? '3 3' : undefined"
                    />
                    <text :x="PAD_L - 8" :y="g.y + 4" text-anchor="end" font-size="11" fill="var(--ui-muted)">{{ g.val }}</text>
                  </g>
                  <line
                    v-if="hoverIdx !== null"
                    :x1="trendScale.xAt(hoverIdx)" :y1="PAD_T"
                    :x2="trendScale.xAt(hoverIdx)" :y2="PAD_T + INNER_H"
                    stroke="var(--ui-primary)" stroke-width="1.2" stroke-dasharray="3 3" opacity="0.55"
                  />
                  <path v-if="trendScale.areaPath" :d="trendScale.areaPath" fill="url(#blogPubAreaGrad)" />
                  <path v-if="trendScale.crtPath" :d="trendScale.crtPath" fill="none" stroke="var(--ui-violet)" stroke-width="2" stroke-dasharray="5 4" />
                  <path v-if="trendScale.pubPath" :d="trendScale.pubPath" fill="none" stroke="var(--ui-primary)" stroke-width="2.5" />
                  <text
                    v-for="(p, i) in trendPoints"
                    :key="'lbl-' + p.label"
                    :x="trendScale.xAt(i)"
                    :y="CHART_H - 6"
                    text-anchor="middle"
                    font-size="11"
                    fill="var(--ui-muted)"
                  >{{ p.label }}</text>
                  <g v-for="(p, i) in trendPoints" :key="'pt-' + p.label">
                    <circle
                      :cx="trendScale.crtCoords[i].x" :cy="trendScale.crtCoords[i].y"
                      :r="hoverIdx === i ? 4.5 : 3" fill="var(--ui-surface)" stroke="var(--ui-violet)" stroke-width="2"
                    />
                    <circle
                      :cx="trendScale.pubCoords[i].x" :cy="trendScale.pubCoords[i].y"
                      :r="hoverIdx === i ? 5 : 3.5" fill="var(--ui-surface)" stroke="var(--ui-primary)" stroke-width="2.2"
                    />
                    <rect
                      :x="trendScale.xAt(i) - trendScale.hitWidth / 2"
                      :y="PAD_T"
                      :width="trendScale.hitWidth"
                      :height="INNER_H"
                      fill="transparent"
                      style="cursor:pointer"
                      @mouseenter="hoverIdx = i"
                    />
                  </g>
                </svg>
                <div v-if="hoverPoint" class="chart-tip" :style="{ left: tipLeftPercent + '%' }">
                  <strong>{{ hoverPoint.label }}</strong>
                  <div class="chart-tip-row"><span>发布文章</span><span>{{ hoverPoint.published }} 篇</span></div>
                  <div class="chart-tip-row"><span>新建文章</span><span>{{ hoverPoint.created }} 篇</span></div>
                </div>
              </div>
            </div>
          </article>

          <article class="dash-panel" aria-label="文章状态构成">
            <div class="panel-head">
              <div class="panel-head-left">
                <h2>文章状态构成</h2>
                <small>点击状态项下钻筛选</small>
              </div>
            </div>
            <div class="panel-body">
              <div class="donut-layout">
                <div class="donut-box">
                  <svg width="168" height="168" viewBox="0 0 168 168" role="img" aria-label="文章状态环形图">
                    <circle
                      v-if="!summary.totalPosts"
                      cx="84" cy="84" :r="DONUT_R" fill="none" stroke="var(--ui-neutral-bg)" stroke-width="18"
                    />
                    <circle
                      v-for="arc in donutArcs"
                      :key="arc.key"
                      cx="84" cy="84" :r="DONUT_R" fill="none"
                      :stroke="arc.color"
                      :stroke-width="donutHover === arc.key ? 21 : 18"
                      :stroke-dasharray="arc.dashArray"
                      :stroke-dashoffset="arc.dashOffset"
                      transform="rotate(-90 84 84)"
                      class="donut-arc"
                      @mouseenter="donutHover = arc.key"
                      @mouseleave="donutHover = null"
                      @click="goPosts(arc.query)"
                    />
                  </svg>
                  <div class="donut-center">
                    <strong>{{ pct(summary.publishedPosts, summary.totalPosts) }}%</strong>
                    <small>发布率</small>
                  </div>
                </div>
                <div class="donut-legend">
                  <button
                    v-for="item in donutItems"
                    :key="item.key"
                    type="button"
                    class="donut-item"
                    :class="{ active: donutHover === item.key }"
                    @mouseenter="donutHover = item.key"
                    @mouseleave="donutHover = null"
                    @click="goPosts(item.query)"
                  >
                    <span class="donut-item-l">
                      <i class="swatch dot" :style="{ background: item.color }" />{{ item.label }}
                    </span>
                    <span class="donut-item-r">
                      <strong>{{ item.count }}</strong>
                      <small>{{ pct(item.count, summary.totalPosts) }}%</small>
                    </span>
                  </button>
                </div>
              </div>
            </div>
          </article>
        </section>

        <!-- Row 3: Categories + Authors + Content Health -->
        <section class="bottom-row">
          <article class="dash-panel" aria-label="顶级分类内容占比">
            <div class="panel-head">
              <div class="panel-head-left">
                <h2>分类内容占比</h2>
                <small>Top 5 顶级分类（含子级汇总）</small>
              </div>
              <button v-if="canReadCategory" type="button" class="text" @click="goCategories">分类管理 →</button>
            </div>
            <div class="panel-body">
              <div v-if="dashboard?.topCategories.length" class="stat-list">
                <button
                  v-for="cat in dashboard.topCategories"
                  :key="cat.id"
                  type="button"
                  class="bar-btn"
                  @click="goPosts({ categoryId: cat.id })"
                >
                  <div class="bar-head">
                    <span class="bar-name">
                      <span>{{ cat.name }}</span>
                      <span v-if="!cat.enabled" class="dash-badge neutral">停用</span>
                    </span>
                    <span class="bar-val"><strong>{{ cat.count }}</strong> 篇 · {{ pct(cat.count, summary.totalPosts) }}%</span>
                  </div>
                  <div class="track">
                    <div class="fill-primary" :style="{ width: Math.max(6, Math.round((cat.count / maxCatCount) * 100)) + '%' }" />
                  </div>
                </button>
              </div>
              <div v-else class="empty-state"><small>暂无分类统计数据</small></div>
            </div>
          </article>

          <article class="dash-panel" aria-label="作者产出贡献">
            <div class="panel-head">
              <div class="panel-head-left">
                <h2>作者产出贡献</h2>
                <small>已发布与草稿分布</small>
              </div>
              <div class="legend-inline">
                <span><i class="swatch dot" style="background:var(--ui-success)" />发布</span>
                <span><i class="swatch dot" style="background:var(--ui-selected-bg);border:1px solid var(--ui-primary)" />草稿</span>
              </div>
            </div>
            <div class="panel-body">
              <div v-if="dashboard?.topAuthors.length" class="stat-list">
                <div v-for="author in dashboard.topAuthors" :key="author.authorId" class="author-row">
                  <div class="author-top">
                    <div class="author-id">
                      <span class="author-av">{{ initialChar(author.authorName) }}</span>
                      <span class="author-name">{{ author.authorName }}</span>
                    </div>
                    <span class="author-meta">
                      <strong>{{ author.published + author.draft + author.offline }}</strong> 篇（发 {{ author.published }} / 草 {{ author.draft }}）
                    </span>
                  </div>
                  <div class="track">
                    <div class="fill-pub" :style="{ width: Math.round((author.published / maxAuthorCount) * 100) + '%' }" />
                    <div class="fill-draft" :style="{ width: Math.round((author.draft / maxAuthorCount) * 100) + '%' }" />
                  </div>
                </div>
              </div>
              <div v-else class="empty-state"><small>暂无作者产出统计</small></div>
            </div>
          </article>

          <article class="dash-panel" aria-label="内容完整度巡检">
            <div class="panel-head">
              <div class="panel-head-left">
                <h2>内容完整度巡检</h2>
                <small>基于现有内容字段实时核查</small>
              </div>
            </div>
            <div class="panel-body">
              <div class="health-list">
                <button type="button" class="health-item" @click="goPosts()">
                  <div class="health-left">
                    <span class="health-title">封面图配置率</span>
                    <small>{{ health.withCoverCount }} / {{ summary.totalPosts }} 篇已配置 OSS 封面</small>
                  </div>
                  <span class="health-val ok">{{ pct(health.withCoverCount, summary.totalPosts) }}%</span>
                </button>

                <button type="button" class="health-item" @click="goPosts()">
                  <div class="health-left">
                    <span class="health-title">无标签文章</span>
                    <small>{{ health.untaggedCount ? '建议补充标签提升检索命中' : '所有文章均已打标签' }}</small>
                  </div>
                  <span class="health-val" :class="health.untaggedCount ? 'warn' : 'ok'">{{ health.untaggedCount }} 篇</span>
                </button>

                <button type="button" class="health-item" @click="goCategories">
                  <div class="health-left">
                    <span class="health-title">停用分类下残留文章</span>
                    <small>{{ health.disabledCategoryPostCount ? '所属分类已停用，建议评估迁移' : '无停用分类残留' }}</small>
                  </div>
                  <span class="health-val" :class="health.disabledCategoryPostCount ? 'warn' : 'ok'">{{ health.disabledCategoryPostCount }} 篇</span>
                </button>

                <button type="button" class="health-item" @click="goPosts({ pinnedOnly: 'true' })">
                  <div class="health-left">
                    <span class="health-title">当前置顶推荐</span>
                    <small>固定展示在文章列表前部</small>
                  </div>
                  <span class="health-val">{{ health.pinnedCount }} 篇</span>
                </button>
              </div>
            </div>
          </article>
        </section>
      </template>
    </template>
  </section>
</template>

<style scoped>
.dash-page { display: grid; gap: 20px; min-width: 0; }
.ic { width: 16px; height: 16px; flex: none; fill: none; stroke: currentColor; stroke-width: 1.75; stroke-linecap: round; stroke-linejoin: round; }

/* Header */
.dash-head { display: flex; align-items: center; justify-content: space-between; gap: 16px; flex-wrap: wrap; }
.head-left { display: grid; gap: 4px; min-width: 0; }
.head-title-row { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; }
.head-actions { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; }
.head-actions button.primary { display: inline-flex; align-items: center; gap: 6px; padding-inline: 16px; }

.range-tabs { display: inline-flex; align-items: center; gap: 3px; padding: 3px; border-radius: 8px; background: var(--ui-surface); border: 1px solid var(--ui-divider); }
.range-tabs button { min-height: 30px; padding: 3px 12px; border: 0; border-radius: 6px; background: transparent; color: var(--ui-secondary); font-size: 13px; }
.range-tabs button:hover:enabled { background: var(--ui-canvas); color: var(--ui-text); }
.range-tabs button[aria-pressed="true"] { background: var(--ui-selected-bg); color: var(--ui-selected); font-weight: 600; }

.dash-badge { display: inline-flex; align-items: center; padding: 2px 8px; border-radius: 4px; font-size: 12px; line-height: 18px; font-weight: 500; white-space: nowrap; }
.dash-badge.primary { color: var(--ui-selected); background: var(--ui-selected-bg); }
.dash-badge.neutral { color: var(--ui-neutral); background: var(--ui-neutral-bg); }

/* Row 1: KPI */
.kpi-grid { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 16px; }
.kpi-card {
  background: var(--ui-surface); border: 1px solid var(--ui-divider); border-radius: 12px;
  padding: 18px 20px; display: grid; gap: 10px; text-align: left; width: 100%; min-height: auto; font-weight: 400;
  transition: border-color .16s ease-out, box-shadow .16s ease-out, transform .16s ease-out;
}
.kpi-card:hover:enabled { background: var(--ui-surface); color: var(--ui-text); border-color: var(--ui-primary); box-shadow: 0 6px 16px rgb(23 30 54 / 7%); transform: translateY(-2px); }
.kpi-top { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.kpi-label { font-size: 13px; font-weight: 500; color: var(--ui-secondary); }
.kpi-icon { width: 32px; height: 32px; border-radius: 8px; display: grid; place-items: center; flex: none; }
.kpi-icon.primary { background: var(--ui-selected-bg); color: var(--ui-selected); }
.kpi-icon.success { background: var(--ui-success-bg); color: var(--ui-success); }
.kpi-icon.warning { background: var(--ui-warning-bg); color: var(--ui-warning); }
.kpi-icon.info { background: var(--ui-info-bg); color: var(--ui-info); }
.kpi-val { display: flex; align-items: baseline; gap: 8px; flex-wrap: wrap; }
.kpi-num { font-size: 28px; line-height: 34px; font-weight: 700; color: var(--ui-text); letter-spacing: -.4px; }
.kpi-sub-num { font-size: 16px; font-weight: 500; color: var(--ui-muted); }
.kpi-delta { font-size: 12px; font-weight: 500; color: var(--ui-success); background: var(--ui-success-bg); padding: 1px 8px; border-radius: 999px; }
.kpi-delta.neutral { color: var(--ui-neutral); background: var(--ui-neutral-bg); }
.kpi-foot { font-size: 12px; color: var(--ui-muted); display: flex; align-items: center; justify-content: space-between; gap: 6px; }

/* Panels */
.dash-panel { background: var(--ui-surface); border: 1px solid var(--ui-divider); border-radius: 12px; min-width: 0; display: flex; flex-direction: column; }
.panel-head { padding: 15px 20px; border-bottom: 1px solid var(--ui-divider); display: flex; align-items: center; justify-content: space-between; gap: 12px; flex-wrap: wrap; }
.panel-head h2 { font-size: 16px; line-height: 24px; }
.panel-head-left { display: grid; gap: 2px; }
.panel-body { padding: 18px 20px; flex: 1; display: flex; flex-direction: column; justify-content: center; }

/* Row 2: Main Charts */
.charts-row { display: grid; grid-template-columns: minmax(0, 1.72fr) minmax(300px, 1fr); gap: 20px; align-items: stretch; }
.legend-inline { display: flex; align-items: center; gap: 14px; font-size: 12px; color: var(--ui-secondary); }
.legend-inline span { display: inline-flex; align-items: center; gap: 6px; }
.swatch { width: 10px; height: 10px; border-radius: 3px; display: inline-block; }
.swatch.dot { border-radius: 50%; width: 8px; height: 8px; }

.trend-wrap { position: relative; width: 100%; min-height: 230px; }
.trend-svg { width: 100%; height: 230px; display: block; overflow: visible; }
.chart-tip {
  position: absolute; top: 8px; pointer-events: none; z-index: 2;
  background: var(--ui-nav); color: var(--ui-surface); padding: 8px 12px; border-radius: 8px;
  font-size: 12px; line-height: 18px; box-shadow: var(--ui-shadow); white-space: nowrap; transform: translateX(-50%);
}
.chart-tip strong { display: block; font-weight: 600; margin-bottom: 3px; }
.chart-tip-row { display: flex; align-items: center; justify-content: space-between; gap: 14px; }

.donut-layout { display: grid; grid-template-columns: 168px minmax(0, 1fr); gap: 18px; align-items: center; }
.donut-box { position: relative; width: 168px; height: 168px; margin: 0 auto; }
.donut-arc { transition: stroke-width .16s ease-out; cursor: pointer; }
.donut-center { position: absolute; inset: 0; display: grid; place-content: center; text-align: center; pointer-events: none; }
.donut-center strong { font-size: 24px; line-height: 28px; color: var(--ui-text); }
.donut-legend { display: grid; gap: 8px; }
.donut-item {
  width: 100%; display: flex; align-items: center; justify-content: space-between; gap: 8px;
  padding: 8px 10px; min-height: auto; border-radius: 8px; border: 1px solid transparent; background: var(--ui-canvas); font-weight: 400;
}
.donut-item:hover:enabled, .donut-item.active { background: var(--ui-selected-bg); border-color: var(--ui-primary); color: var(--ui-text); }
.donut-item-l { display: inline-flex; align-items: center; gap: 8px; font-size: 13px; color: var(--ui-text); }
.donut-item-r { display: inline-flex; align-items: baseline; gap: 6px; font-size: 13px; }
.donut-item-r strong { font-weight: 600; color: var(--ui-text); }

/* Row 3: Bottom 3 Panels */
.bottom-row { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 20px; align-items: stretch; }
.stat-list { display: grid; gap: 12px; }
.bar-btn {
  display: grid; gap: 6px; padding: 6px 8px; margin: -4px -8px; border-radius: 8px; width: calc(100% + 16px);
  border: 0; background: transparent; min-height: auto; text-align: left; font-weight: 400;
}
.bar-btn:hover:enabled { background: var(--ui-canvas); color: var(--ui-text); }
.bar-head { display: flex; align-items: center; justify-content: space-between; gap: 8px; font-size: 13px; }
.bar-name { color: var(--ui-text); font-weight: 500; display: inline-flex; align-items: center; gap: 6px; min-width: 0; }
.bar-val { font-size: 12px; color: var(--ui-secondary); white-space: nowrap; }
.bar-val strong { color: var(--ui-text); font-weight: 600; }
.track { height: 6px; border-radius: 999px; background: var(--ui-neutral-bg); overflow: hidden; display: flex; }
.fill-primary { height: 100%; border-radius: 999px; background: var(--ui-primary); }
.fill-pub { height: 100%; background: var(--ui-success); }
.fill-draft { height: 100%; background: var(--ui-primary); opacity: .35; }

.author-row { display: grid; gap: 6px; }
.author-top { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.author-id { display: flex; align-items: center; gap: 8px; min-width: 0; }
.author-av {
  width: 24px; height: 24px; border-radius: 50%; background: var(--ui-selected-bg); color: var(--ui-selected);
  display: grid; place-items: center; font-size: 11px; font-weight: 700; flex: none;
}
.author-name { font-size: 13px; font-weight: 500; color: var(--ui-text); }
.author-meta { font-size: 12px; color: var(--ui-muted); white-space: nowrap; }
.author-meta strong { color: var(--ui-text); }

.health-list { display: grid; gap: 10px; }
.health-item {
  display: flex; align-items: center; justify-content: space-between; gap: 12px;
  padding: 10px 12px; border-radius: 9px; background: var(--ui-canvas); border: 1px solid transparent;
  width: 100%; min-height: auto; text-align: left; font-weight: 400;
}
.health-item:hover:enabled { background: var(--ui-selected-bg); border-color: var(--ui-primary); color: var(--ui-text); }
.health-left { display: grid; gap: 2px; min-width: 0; }
.health-title { font-size: 13px; font-weight: 500; color: var(--ui-text); }
.health-val { font-size: 15px; font-weight: 700; color: var(--ui-text); white-space: nowrap; }
.health-val.warn { color: var(--ui-warning); }
.health-val.ok { color: var(--ui-success); }

.empty-state { padding: 24px 12px; text-align: center; }

/* Fallback for roles without blog.post.read */
.fallback-grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(min(100%, 240px), 1fr)); gap: 14px; }
.entry-card {
  padding: 16px 18px; border-radius: 12px; border: 1px solid var(--ui-divider); background: var(--ui-surface);
  display: flex; align-items: center; justify-content: space-between; gap: 12px; text-decoration: none; color: var(--ui-text);
  transition: border-color .16s ease-out, box-shadow .16s ease-out, transform .16s ease-out;
}
.entry-card:hover, .entry-card:focus-visible { border-color: var(--ui-primary); box-shadow: 0 6px 16px rgb(23 30 54 / 7%); transform: translateY(-2px); }
.entry-text { display: grid; gap: 4px; min-width: 0; }
.entry-text strong { font-size: 15px; line-height: 22px; color: var(--ui-text); }
.entry-go { color: var(--ui-primary); font-weight: 600; flex: none; }

@media (max-width: 1279px) {
  .bottom-row { grid-template-columns: repeat(2, minmax(0, 1fr)); }
}
@media (max-width: 1199px) {
  .kpi-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .charts-row { grid-template-columns: 1fr; }
}
@media (max-width: 767px) {
  .kpi-grid, .bottom-row, .donut-layout { grid-template-columns: 1fr; }
}
@media (prefers-reduced-motion: reduce) {
  *, *::before, *::after { transition: none !important; }
}
</style>
