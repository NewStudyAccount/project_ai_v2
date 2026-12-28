import { defineConfig } from 'vitest/config'
import vue from '@vitejs/plugin-vue'

export default defineConfig({
  plugins: [vue()],
  server: {
    host: 'localhost', port: 5174, strictPort: true,
    proxy: {
      '/api/scaffold-app': {
        target: 'http://127.0.0.1:18100',
        configure: proxy => proxy.on('proxyReq', req => req.removeHeader('cookie')),
      },
    },
  },
  test: {environment:'jsdom'},
})
