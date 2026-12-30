import { defineConfig } from 'vitest/config'
import vue from '@vitejs/plugin-vue'

export default defineConfig({
  plugins: [vue()],
  server: {
    host: 'localhost', port: 5175, strictPort: true,
    proxy: {
      '/api/blog-app': {
        target: 'http://127.0.0.1:18200',
        configure: proxy => proxy.on('proxyReq', req => req.removeHeader('cookie')),
      },
    },
  },
  test: {environment:'jsdom'},
})
