import { createRouter, createWebHistory } from 'vue-router'
import { routeAccess } from '../stores/workspace'
import { pages } from './pages'

export const router = createRouter({
  history: createWebHistory(),
  routes: [
    ...pages.map(({ component, passPage, ...page }) => ({
      path: page.path,
      name: page.key,
      component,
      props: passPage ? { page } : false,
    })),
    { path: '/:pathMatch(.*)*', component: { render: () => null } },
  ],
})

router.beforeEach(to => routeAccess(to.name))
