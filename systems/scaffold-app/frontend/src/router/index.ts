import { createRouter, createWebHistory } from 'vue-router'
import { routeAccess } from '../stores/workspace'
import ManagementPage from '../views/system/ManagementPage.vue'
import { pages, type Key } from './pages'

function componentFor(key: Key) {
  switch (key) {
    case 'ossFile': return () => import('../views/oss/FilePage.vue')
    case 'ossStorage': return () => import('../views/oss/StoragePage.vue')
    case 'home':
    case 'profile': return () => import('../views/home/HomePage.vue')
    case 'dictionary': return () => import('../views/dictionary/DictionaryPage.vue')
    default: return ManagementPage
  }
}

export const router = createRouter({
  history: createWebHistory(),
  routes: [
    ...pages.map(page => ({
      path: page.path,
      name: page.key,
      component: componentFor(page.key),
      props: ['dictionary', 'ossFile', 'ossStorage'].includes(page.key) ? false : { page },
    })),
    { path: '/:pathMatch(.*)*', component: { render: () => null } },
  ],
})

router.beforeEach(to => routeAccess(to.name))
