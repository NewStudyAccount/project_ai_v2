import { createApp } from 'vue'
import { createRouter, createWebHistory } from 'vue-router'
import 'element-plus/dist/index.css'
import './assets/theme.css'
import { pinia } from './pinia'
import App from './App.vue'
import Management from './Management.vue'
import { pages, permission, routeAccess } from './workspace'

const router=createRouter({
  history:createWebHistory(),
  routes:[
    ...pages.map(page => ({
      path:page.path, name:page.key,
      component:page.key==='ossFile'?()=>import('./oss/FilePage.vue')
        :page.key==='ossStorage'?()=>import('./oss/StoragePage.vue')
        :page.key==='home'||page.key==='profile'?()=>import('./HomePage.vue')
        :page.key==='dictionary'?()=>import('./dictionary/DictionaryPage.vue'):Management,
      props:['dictionary','ossFile','ossStorage'].includes(page.key)?false:{page},
    })),
    {path:'/:pathMatch(.*)*',component:{render:()=>null}},
  ],
})
router.beforeEach(to => routeAccess(to.name))
createApp(App).use(pinia).use(router).directive('permission',permission).mount('#app')
