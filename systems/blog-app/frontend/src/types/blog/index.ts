export type PostStatus = 'DRAFT' | 'PUBLISHED' | 'OFFLINE'
export type TagColor = 'primary' | 'info' | 'success' | 'warning' | 'neutral'

export interface CategoryView {
  id: string
  parentId: string | null
  code: string
  name: string
  description: string | null
  sortNo: number
  enabled: boolean
  depth: number
  path: string
  directPostCount: number
  totalPostCount: number
  childCount: number
  version: string
  createdAt: string
  updatedAt: string
}

export interface CategorySaveRequest {
  parentId: string | null
  code: string
  name: string
  description: string | null
  sortNo: number
  enabled: boolean
}

export interface CategoryUpdateRequest extends CategorySaveRequest {
  version: string
}

export interface TagView {
  id: string
  code: string
  name: string
  color: TagColor
  postCount: number
  version: string
  createdAt: string
  updatedAt: string
}

export interface TagSaveRequest {
  code: string
  name: string
  color: TagColor
}

export interface TagUpdateRequest extends TagSaveRequest {
  version: string
}

export interface MediaItem {
  id: string
  originalName: string
  url: string
  fileSize: number
  role?: 'cover' | 'content'
}

export interface PostSummaryView {
  id: string
  title: string
  summary: string
  categoryId: string
  categoryName: string
  categoryPath: string
  categoryEnabled: boolean
  tags: TagView[]
  coverFileId: string | null
  coverUrl: string | null
  status: PostStatus
  pinned: boolean
  authorId: string
  authorName: string
  publishedAt: string | null
  version: string
  createdAt: string
  updatedAt: string
}

export interface PostDetailView extends PostSummaryView {
  contentMd: string
  contentFileIds: string[]
  media: MediaItem[]
}

export interface StatusCounts {
  ALL: number
  DRAFT: number
  PUBLISHED: number
  OFFLINE: number
}

export interface PostPageView {
  items: PostSummaryView[]
  total: number
  page: number
  size: number
  counts: StatusCounts
}

export interface PostSaveRequest {
  title: string
  summary: string | null
  contentMd: string
  categoryId: string
  tagIds: string[]
  coverFileId: string | null
  contentFileIds: string[]
  pinned: boolean
  publish: boolean
}

export interface PostUpdateRequest extends PostSaveRequest {
  version: string
}

export interface DashboardSummary {
  totalPosts: number
  publishedPosts: number
  draftPosts: number
  offlinePosts: number
  pinnedPosts: number
  enabledCategories: number
  totalCategories: number
  totalTags: number
  avgTagsPerPost: number
  newPosts30d: number
  newPosts6m: number
}

export interface DashboardTrendPoint {
  label: string
  created: number
  published: number
}

export interface DashboardTrendSeries {
  last30d: DashboardTrendPoint[]
  last6m: DashboardTrendPoint[]
}

export interface DashboardCategoryStat {
  id: string
  name: string
  count: number
  enabled: boolean
}

export interface DashboardAuthorStat {
  authorId: string
  authorName: string
  published: number
  draft: number
  offline: number
}

export interface DashboardHealthStats {
  withCoverCount: number
  untaggedCount: number
  disabledCategoryPostCount: number
  pinnedCount: number
}

export interface DashboardView {
  summary: DashboardSummary
  trends: DashboardTrendSeries
  topCategories: DashboardCategoryStat[]
  topAuthors: DashboardAuthorStat[]
  health: DashboardHealthStats
}
