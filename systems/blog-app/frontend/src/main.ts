import { createApp } from 'vue'
import 'element-plus/dist/index.css'
import './assets/theme.css'
import './assets/oss.css'
import App from './App.vue'
import { router } from './router'
import { pinia } from './stores/pinia'
import { permission } from './stores/workspace'

createApp(App).use(pinia).use(router).directive('permission', permission).mount('#app')
