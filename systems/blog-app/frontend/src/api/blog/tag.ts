import { api, queryString } from '../client'
import type { TagSaveRequest, TagUpdateRequest, TagView } from '../../types/blog'

export async function listTags(keyword?: string) {
  const qs = queryString({ keyword })
  const res = await api<{ items: TagView[] }>('/tags' + (qs ? '?' + qs : ''), 'GET', undefined, undefined, 'blog')
  return res.items
}

export function createTag(body: TagSaveRequest) {
  return api<TagView>('/tags', 'POST', body, undefined, 'blog')
}

export function updateTag(id: string, body: TagUpdateRequest) {
  return api<TagView>(`/tags/${encodeURIComponent(id)}`, 'PUT', body, undefined, 'blog')
}

export function deleteTag(id: string, version: string) {
  const qs = queryString({ version })
  return api<void>(`/tags/${encodeURIComponent(id)}?${qs}`, 'DELETE', undefined, undefined, 'blog')
}
