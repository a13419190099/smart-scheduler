import { createRouter, createWebHistory } from 'vue-router'
import AppLayout from '../views/AppLayout.vue'

/** 路由表：登录页公开，其余页面需要登录（在路由守卫里判断）。 */
const routes = [
  { path: '/login', name: 'Login', component: () => import('../views/Login.vue'), meta: { public: true } },
  {
    path: '/',
    component: AppLayout,
    redirect: '/schedule',
    children: [
      { path: 'schedule', name: 'Schedule', component: () => import('../views/Schedule.vue'), meta: { title: '课表管理' } },
      { path: 'teacher', name: 'Teacher', component: () => import('../views/CrudPage.vue'), meta: { title: '教师管理', resource: 'teachers' } },
      { path: 'classroom', name: 'Classroom', component: () => import('../views/CrudPage.vue'), meta: { title: '教室管理', resource: 'classrooms' } },
      { path: 'course', name: 'Course', component: () => import('../views/CrudPage.vue'), meta: { title: '课程管理', resource: 'courses' } },
      { path: 'term', name: 'Term', component: () => import('../views/CrudPage.vue'), meta: { title: '学期管理', resource: 'terms' } },
      { path: 'constraint', name: 'Constraint', component: () => import('../views/CrudPage.vue'), meta: { title: '约束规则', resource: 'constraints' } },
      { path: 'user', name: 'User', component: () => import('../views/UserPage.vue'), meta: { title: '用户管理' } },
      { path: 'role', name: 'Role', component: () => import('../views/RolePage.vue'), meta: { title: '角色管理' } },
      { path: 'audit', name: 'Audit', component: () => import('../views/AuditPage.vue'), meta: { title: '审计日志' } },
      { path: 'ai', name: 'AiAsk', component: () => import('../views/AiAsk.vue'), meta: { title: 'AI 规则问答' } }
    ]
  }
]

const router = createRouter({
  history: createWebHistory(),
  routes
})

// 路由守卫：未登录跳登录页
router.beforeEach((to, from, next) => {
  const token = localStorage.getItem('accessToken')
  if (!to.meta.public && !token) {
    next('/login')
  } else if (to.path === '/login' && token) {
    next('/schedule')
  } else {
    next()
  }
})

export default router
