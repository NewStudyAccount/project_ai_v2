import { defineConfig } from 'vitest/config'
import vue from '@vitejs/plugin-vue'
import { readFileSync } from 'node:fs'

const cert = process.env.SCAFFOLD_TLS_CERT
const key = process.env.SCAFFOLD_TLS_KEY
export default defineConfig({
  plugins: [vue()],
  server: {
    host: 'localhost', port: 5174, strictPort: true,
    https: cert && key ? {cert: readFileSync(cert), key: readFileSync(key)} : undefined,
    proxy: {'/api/scaffold-app': 'http://localhost:18100'},
  },
  test: {environment:'jsdom'},
})
