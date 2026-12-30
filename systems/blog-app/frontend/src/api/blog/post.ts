import { api, queryString } from '../client'
import type {
  MediaItem,
  PostDetailView,
  PostPageView,
  PostSaveRequest,
  PostStatus,
  PostUpdateRequest,
} from '../../types/blog'

export function listPosts(params: {
  keyword?: string
  status?: PostStatus | ''
  categoryId?: string
  tagId?: string
  pinnedOnly?: boolean
  page?: number
  size?: number
}) {
  const qs = queryString({
    keyword: params.keyword,
    status: params.status || undefined,
    categoryId: params.categoryId,
    tagId: params.tagId,
    pinnedOnly: params.pinnedOnly ? true : undefined,
    page: params.page,
    size: params.size,
  })
  return api<PostPageView>('/posts' + (qs ? '?' + qs : ''), 'GET', undefined, undefined, 'blog')
}

export function getPostDetail(id: string) {
  return api<PostDetailView>(`/posts/${encodeURIComponent(id)}`, 'GET', undefined, undefined, 'blog')
}

export function createPost(body: PostSaveRequest) {
  return api<PostDetailView>('/posts', 'POST', body, undefined, 'blog')
}

export function updatePost(id: string, body: PostUpdateRequest) {
  return api<PostDetailView>(`/posts/${encodeURIComponent(id)}`, 'PUT', body, undefined, 'blog')
}

export function changePostStatus(id: string, status: PostStatus, version: string) {
  return api<PostDetailView>(`/posts/${encodeURIComponent(id)}/status`, 'PATCH', { status, version }, undefined, 'blog')
}

export function togglePostPinned(id: string, pinned: boolean, version: string) {
  return api<PostDetailView>(`/posts/${encodeURIComponent(id)}/pinned`, 'PATCH', { pinned, version }, undefined, 'blog')
}

export function deletePost(id: string, version: string) {
  const qs = queryString({ version })
  return api<void>(`/posts/${encodeURIComponent(id)}?${qs}`, 'DELETE', undefined, undefined, 'blog')
}

export function stageBlogMedia(file: File) {
  const form = new FormData()
  form.append('file', file)
  return api<MediaItem>('/media/stage', 'POST', form, undefined, 'blog')
}
