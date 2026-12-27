import { createApp } from 'vue'
import { createRouter, createWebHistory } from 'vue-router'
import App from './App.vue'
import LoginPage from './features/account/LoginPage.vue'
import './assets/theme.css'
import './assets/workspace.css'
import { complete, ended, finish, signedIn, start } from './session'
import Workspace from './Workspace.vue'
import ExitPage from './ExitPage.vue'

const query = location.pathname === '/oauth/callback' ? new URLSearchParams(location.search) : null
if (query) history.replaceState(null, '', '/oauth/callback')

const router = createRouter({
  history: createWebHistory(),
  routes: [
    { path: '/', redirect: '/home' },
    { path: '/login', component: LoginPage },
    { path: '/sign-out', component: ExitPage },
    { path: '/oauth/callback', component: Workspace },
    ...['/home', '/me', '/me/sessions', '/admin/users', '/admin/users/:id/access',
      '/admin/users/:id/sessions', '/admin/systems', '/admin/clients', '/admin/audit']
      .map(path => ({ path, component: Workspace, meta: { protected: true } })),
    { path: '/:pathMatch(.*)*', redirect: '/home' },
  ],
})

router.beforeEach(async to => {
  try {
    if (to.path === '/oauth/callback') {
      if (!query) throw new Error()
      return { path: await complete(query), replace: true }
    }
    if (to.meta.protected && !signedIn() && !ended.value) await start(to.path)
  } catch {
    finish('无法完成身份验证，请从认证中心重新进入。')
  }
})
createApp(App).use(router).mount('#app')
