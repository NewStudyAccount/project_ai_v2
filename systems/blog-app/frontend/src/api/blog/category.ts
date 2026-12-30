import { api, queryString } from '../client'
import type { CategorySaveRequest, CategoryUpdateRequest, CategoryView } from '../../types/blog'

export async function listCategories(params: { keyword?: string; enabled?: boolean } = {}) {
  const qs = queryString(params)
  const res = await api<{ items: CategoryView[] }>('/categories' + (qs ? '?' + qs : ''), 'GET', undefined, undefined, 'blog')
  return res.items
}

export function createCategory(body: CategorySaveRequest) {
  return api<CategoryView>('/categories', 'POST', body, undefined, 'blog')
}

export function updateCategory(id: string, body: CategoryUpdateRequest) {
  return api<CategoryView>(`/categories/${encodeURIComponent(id)}`, 'PUT', body, undefined, 'blog')
}

export function toggleCategoryEnabled(id: string, enabled: boolean, version: string) {
  return api<CategoryView>(`/categories/${encodeURIComponent(id)}/enabled`, 'PATCH', { enabled, version }, undefined, 'blog')
}

export function deleteCategory(id: string, version: string) {
  const qs = queryString({ version })
  return api<void>(`/categories/${encodeURIComponent(id)}?${qs}`, 'DELETE', undefined, undefined, 'blog')
}
