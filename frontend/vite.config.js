import { defineConfig } from 'vite'
import react from '@vitejs/plugin-react'

const backend = {
  target: process.env.RAG_BACKEND_URL || 'http://127.0.0.1:18080',
  changeOrigin: true,
}

export default defineConfig({
  plugins: [react()],
  server: {
    host: '127.0.0.1',
    proxy: {
      '/auth/': backend,
      '/api/user': backend,
      '/knowledge-base': backend,
      '/rag/v3/': backend,
    },
  },
})
