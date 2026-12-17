<script setup lang="ts">
import {
  ChatDotSquare,
  DataAnalysis,
  Document,
  Grid,
  Lock,
  SwitchButton,
  Stamp,
  TrendCharts,
  Trophy,
  User,
  Warning,
} from '@element-plus/icons-vue'
import { computed, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'

import PasswordChangeDialog from '../modules/auth/components/PasswordChangeDialog.vue'
import { auth, isDemo } from './services'

const route = useRoute()
const router = useRouter()
const title = computed(() => String(route.meta.title || '管理台'))
const showPassword = ref(false)
const passwordDemoNotice = ref(false)

/*
行为：打开改密入口，或提示演示账号的密码规则。
实现：真实会话加载表单，样例账号使用固定密码。
*/
function openPassword(): void {
  if (isDemo) {
    passwordDemoNotice.value = true
    return
  }
  showPassword.value = true
}

/*
行为：退出当前标签页的管理员会话。
实现：清除认证状态和在途请求版本，使用替换导航回到登录页。
*/
async function logout(): Promise<void> {
  auth.clearSession()
  await router.replace('/login')
}
</script>

<template>
  <div class="admin-shell">
    <aside class="sidebar">
      <RouterLink to="/users" class="brand">
        <span class="brand-symbol"
          ><el-icon><ChatDotSquare /></el-icon
        ></span>
        <span>朋友圈<span class="brand-caption">ADMIN CONSOLE</span></span>
      </RouterLink>
      <p class="nav-label">工作空间</p>
      <nav aria-label="后台导航" class="side-nav">
        <RouterLink to="/overview" :class="{ active: route.path === '/overview' }">
          <el-icon><Grid /></el-icon><span>总览</span>
        </RouterLink>
        <RouterLink to="/users" :class="{ active: route.path === '/users' }">
          <el-icon><User /></el-icon><span>用户管理</span>
        </RouterLink>
        <RouterLink to="/posts" :class="{ active: route.path === '/posts' }">
          <el-icon><Document /></el-icon><span>动态管理</span>
        </RouterLink>
        <RouterLink to="/campus-entities" :class="{ active: route.path === '/campus-entities' }">
          <el-icon><Stamp /></el-icon><span>条目审核</span>
        </RouterLink>
        <RouterLink to="/sensitive-words" :class="{ active: route.path === '/sensitive-words' }">
          <el-icon><Warning /></el-icon><span>敏感词管理</span>
        </RouterLink>
        <RouterLink to="/rankings" :class="{ active: route.path === '/rankings' }">
          <el-icon><Trophy /></el-icon><span>校园榜单</span>
        </RouterLink>
        <RouterLink to="/statistics" :class="{ active: route.path === '/statistics' }">
          <el-icon><DataAnalysis /></el-icon><span>统计概览</span>
        </RouterLink>
        <RouterLink to="/hot-searches" :class="{ active: route.path === '/hot-searches' }">
          <el-icon><TrendCharts /></el-icon><span>热搜管理</span>
        </RouterLink>
      </nav>
      <div class="sidebar-note">
        <span class="status-dot"></span>管理员工作空间<span>多媒体朋友圈展示系统</span>
      </div>
    </aside>
    <div class="main-shell">
      <header class="topbar">
        <div class="breadcrumb">
          管理台 <span>/</span> <strong>{{ title }}</strong>
        </div>
        <div class="account-actions">
          <span v-if="isDemo" class="demo-chip">样例演示</span>
          <span class="account-avatar">{{ auth.user.value?.nickname.slice(0, 1) || '管' }}</span>
          <span class="account-name">{{ auth.user.value?.nickname }}</span>
          <el-button text @click="openPassword">
            <el-icon><Lock /></el-icon><span>修改密码</span>
          </el-button>
          <el-button text aria-label="退出登录" @click="logout"
            ><el-icon><SwitchButton /></el-icon><span>退出</span></el-button
          >
        </div>
      </header>
      <main class="workspace">
        <el-alert
          v-if="passwordDemoNotice"
          class="workspace-notice"
          title="样例账号使用固定密码。请连接真实后台后再试修改密码。"
          type="info"
          show-icon
          @close="passwordDemoNotice = false"
        />
        <el-alert
          v-if="isDemo"
          class="workspace-notice"
          title="当前为样例演示，所有账号和动态均为虚构数据。"
          type="warning"
          :closable="false"
          show-icon
        />
        <el-alert
          v-if="auth.notice.value"
          class="workspace-notice"
          :title="auth.notice.value"
          type="warning"
          :closable="false"
          show-icon
        />
        <RouterView />
      </main>
      <footer class="workspace-footer">多媒体朋友圈展示系统<span>管理员工作空间</span></footer>
    </div>
    <PasswordChangeDialog v-if="showPassword" @close="showPassword = false" />
  </div>
</template>
