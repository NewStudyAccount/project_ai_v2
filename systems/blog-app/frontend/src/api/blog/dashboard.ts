import { api } from '../client'
import type { DashboardView } from '../../types/blog'

export function getBlogDashboard() {
  return api<DashboardView>('/dashboard', 'GET', undefined, undefined, 'blog')
}
