import { createApp } from 'vue'
import { createRouter, createWebHistory } from 'vue-router'
import 'element-plus/dist/index.css'
import './assets/theme.css'
import App from './App.vue'
import Management from './Management.vue'
import { pages, permission, routeAccess } from './workspace'

const router=createRouter({
  history:createWebHistory(),
  routes:[
    ...pages.map(page => ({path:page.path,name:page.key,component:page.key==='home'||page.key==='profile'?()=>import('./HomePage.vue'):page.key==='dictionary'?()=>import('./dictionary/DictionaryPage.vue'):Management,props:page.key==='dictionary'?false:{page}})),
    {path:'/:pathMatch(.*)*',component:{render:()=>null}},
  ],
})
router.beforeEach(to => routeAccess(to.name))
createApp(App).use(router).directive('permission',permission).mount('#app')
