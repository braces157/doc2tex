import react from '@vitejs/plugin-react'
import { defineConfig } from 'vite'

export default defineConfig({
  root: 'team',
  plugins: [react()],
  build: { outDir: '../dist-team', emptyOutDir: true },
  server: { host: '127.0.0.1', port: 5174, proxy: { '/api': 'http://127.0.0.1:8090' } },
})
