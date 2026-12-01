import vue from '@vitejs/plugin-vue'
import { defineConfig } from 'vite'

// 开发服务器把 /api 请求代理到本机后端：
// 前端代码里 baseURL 是空字符串（相对路径），所以浏览器请求的是
// http://127.0.0.1:5173/api/xxx，由这里转发到 8081。
// 好处：开发与容器生产环境用同一套请求路径，不写死后端地址，
// 也不用依赖后端 CORS（同源请求）。
export default defineConfig({
  plugins: [vue()],
  server: {
    host: '127.0.0.1',
    port: 5173,
    proxy: {
      '/api': {
        target: 'http://127.0.0.1:8081',
        changeOrigin: true
      }
    }
  }
})
