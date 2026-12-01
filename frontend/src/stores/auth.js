import { defineStore } from 'pinia'
import http from '../api'

/** 登录状态：token 和当前用户存 localStorage，刷新页面不丢登录态。 */
export const useAuthStore = defineStore('auth', {
  state: () => ({
    token: localStorage.getItem('accessToken') || '',
    user: JSON.parse(localStorage.getItem('userInfo') || 'null')
  }),
  getters: {
    isLogged: state => !!state.token,
    isAdmin: state => state.user?.roleCode === 'ADMIN'
  },
  actions: {
    async login(username, password) {
      const data = await http.post('/api/auth/login', { username, password })
      this.token = data.accessToken
      this.user = data.user
      localStorage.setItem('accessToken', data.accessToken)
      localStorage.setItem('userInfo', JSON.stringify(data.user))
      return data
    },
    logout() {
      this.token = ''
      this.user = null
      localStorage.removeItem('accessToken')
      localStorage.removeItem('userInfo')
    }
  }
})
