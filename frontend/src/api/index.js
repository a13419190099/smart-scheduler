import axios from 'axios'
import { ElMessage } from 'element-plus'
import router from '../router'

/**
 * axios 统一封装：
 * 1. baseURL 默认空字符串 = 走相对路径 /api/**，由当前访问源自己转发：
 *    - npm run dev 时由 Vite 的 server.proxy 转发到 8081（见 vite.config.js）
 *    - 容器部署时由 nginx 把 /api/ 反代到后端容器（见 nginx.conf）
 *    这样同一份代码在开发和生产都不写死地址，也不依赖浏览器跨域。
 *    需要临时直连别的后端时，用 VITE_API_BASE=http://host:port 覆盖。
 * 2. 请求拦截器自动带 Authorization: Bearer <token>
 * 3. 响应拦截器统一拆 Result {code,message,data}：code=0 返回 data，否则弹错误
 * 4. 401 清登录态并跳登录页
 */
const http = axios.create({
  baseURL: import.meta.env.VITE_API_BASE || '',
  timeout: 30000
})

http.interceptors.request.use(config => {
  const token = localStorage.getItem('accessToken')
  if (token) config.headers.Authorization = `Bearer ${token}`
  return config
})

http.interceptors.response.use(
  response => {
    const res = response.data
    if (res && typeof res === 'object' && 'code' in res) {
      if (res.code === 0) return res.data
      ElMessage.error(res.message || '请求失败')
      return Promise.reject(new Error(res.message || '请求失败'))
    }
    return res
  },
  error => {
    if (error.response?.status === 401) {
      localStorage.removeItem('accessToken')
      localStorage.removeItem('userInfo')
      ElMessage.error('登录已过期，请重新登录')
      router.push('/login')
    } else if (error.response?.data?.message) {
      ElMessage.error(error.response.data.message)
    } else {
      ElMessage.error('网络错误：' + error.message)
    }
    return Promise.reject(error)
  }
)

export default http
