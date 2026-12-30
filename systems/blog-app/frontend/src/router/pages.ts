import { blogRoutes } from './modules/blog'
import { homeRoutes } from './modules/home'
import { ossRoutes } from './modules/oss'
import { profileRoutes } from './modules/profile'
import { systemRoutes } from './modules/system'

export const pages = [
  ...systemRoutes,
  ...homeRoutes,
  ...profileRoutes,
  ...ossRoutes,
  ...blogRoutes,
] as const

export type Page = typeof pages[number]
export type Key = Page['key']
export type StandardPage = Omit<Extract<Page, { passPage: true }>, 'component' | 'passPage'>
export type StandardKey = StandardPage['key']

export const pathFor = (key?: string) => pages.find(page => page.key === key)?.path ?? '/'
