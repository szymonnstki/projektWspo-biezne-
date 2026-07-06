import { defineConfig } from 'vite'
import react from '@vitejs/plugin-react'

export default defineConfig({
  plugins: [react()],
  // 1. Ustawienia dla trybu deweloperskiego (npm run dev)
  server: {
    host: true,            // nasłuch na IPv4 (0.0.0.0), nie tylko IPv6 ::1
    allowedHosts: true,
    proxy: {
      '/api': {
        target: 'http://127.0.0.1:8080',
        changeOrigin: true,
        secure: false,
      }
    }
  },
  // 2. Ustawienia dla trybu produkcyjnego (npm run preview)
  preview: {
    host: true,
    allowedHosts: true,
    proxy: {
      '/api': {
        target: 'http://127.0.0.1:8080',
        changeOrigin: true,
        secure: false,
      }
    }
  }
})
