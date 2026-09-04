import { defineConfig } from 'vite'

export default defineConfig({
  build: {
    outDir: 'dist',
    emptyOutDir: true,
  },
  server: {
    host: '0.0.0.0',
    port: 5173,
    proxy: {
      '/api': 'http://localhost:8080',
      '/public': 'http://localhost:8080',
      '/driver/session': 'http://localhost:8080',
      '/actuator': 'http://localhost:8080',
    },
  },
})
