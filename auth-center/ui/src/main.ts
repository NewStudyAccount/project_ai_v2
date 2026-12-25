import { createApp } from 'vue'
import { createRouter, createWebHistory } from 'vue-router'
import App from './App.vue'
import LoginPage from './features/account/LoginPage.vue'
import ActivationPage from './features/account/ActivationPage.vue'
import './assets/theme.css'

const router = createRouter({
  history: createWebHistory(),
  routes: [
    { path: '/', redirect: '/login' },
    { path: '/login', component: LoginPage },
    { path: '/activate', component: ActivationPage },
  ],
})

createApp(App).use(router).mount('#app')
