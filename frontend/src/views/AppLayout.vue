<script setup>
import { useRouter, useRoute } from 'vue-router'
import { useAuthStore } from '../stores/auth'
import {
  Calendar, User, OfficeBuilding, Reading, Timer, EditPen,
  UserFilled, Lock, Document, ChatDotRound, SwitchButton
} from '@element-plus/icons-vue'

const router = useRouter()
const route = useRoute()
const auth = useAuthStore()

function logout() {
  auth.logout()
  router.push('/login')
}

const menus = [
  { path: '/schedule', title: '课表管理', icon: Calendar },
  { path: '/teacher', title: '教师管理', icon: User },
  { path: '/classroom', title: '教室管理', icon: OfficeBuilding },
  { path: '/course', title: '课程管理', icon: Reading },
  { path: '/term', title: '学期管理', icon: Timer },
  { path: '/constraint', title: '约束规则', icon: EditPen },
  { path: '/user', title: '用户管理', icon: UserFilled, adminOnly: true },
  { path: '/role', title: '角色管理', icon: Lock, adminOnly: true },
  { path: '/audit', title: '审计日志', icon: Document, adminOnly: true },
  { path: '/ai', title: 'AI 规则问答', icon: ChatDotRound }
]
</script>

<template>
  <el-container class="layout">
    <el-aside width="210px" class="aside">
      <div class="logo">🎓 智能排课系统</div>
      <el-menu :default-active="route.path" router background-color="#001529"
               text-color="#bfcbd9" active-text-color="#409eff">
        <el-menu-item v-for="m in menus" :key="m.path" :index="m.path"
                      v-show="!m.adminOnly || auth.isAdmin">
          <el-icon><component :is="m.icon" /></el-icon>
          <span>{{ m.title }}</span>
        </el-menu-item>
      </el-menu>
    </el-aside>
    <el-container>
      <el-header class="header">
        <span class="page-title">{{ route.meta.title || '智能排课系统' }}</span>
        <div class="user-info">
          <span>{{ auth.user?.realName || auth.user?.username }}</span>
          <el-tag size="small" type="success" v-if="auth.isAdmin">管理员</el-tag>
          <el-button type="danger" size="small" plain :icon="SwitchButton" @click="logout">退出</el-button>
        </div>
      </el-header>
      <el-main class="main">
        <router-view />
      </el-main>
    </el-container>
  </el-container>
</template>

<style scoped>
.layout { height: 100vh; }
.aside { background: #001529; overflow-y: auto; }
.logo { height: 60px; line-height: 60px; text-align: center; color: #fff; font-size: 16px; font-weight: bold; border-bottom: 1px solid #1f2d3d; }
.header { background: #fff; display: flex; align-items: center; justify-content: space-between;
          box-shadow: 0 1px 4px rgba(0,0,0,.08); }
.page-title { font-size: 18px; font-weight: 600; }
.user-info { display: flex; align-items: center; gap: 10px; }
.main { background: #f5f7fa; padding: 0; overflow-y: auto; }
.el-menu { border-right: none; }
</style>
