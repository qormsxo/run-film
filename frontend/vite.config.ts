import react from '@vitejs/plugin-react'
import { defineConfig } from 'vite'

// 개발 서버에서 /api 요청은 로컬 백엔드(8080)로 넘긴다.
// Docker 환경에서는 nginx.conf 가 같은 역할을 한다.
export default defineConfig({
  plugins: [react()],
  server: {
    port: 5173,
    proxy: {
      '/api': 'http://localhost:8080',
    },
  },
})
