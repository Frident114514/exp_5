<script setup lang="ts">
import {
  DataAnalysis,
  Document,
  Refresh,
  Stamp,
  TrendCharts,
  User,
  Warning,
} from '@element-plus/icons-vue'
import { ElRadioButton, ElRadioGroup } from 'element-plus'
import { computed, onMounted, onScopeDispose, ref, shallowRef, watch } from 'vue'
import { useRouter } from 'vue-router'

import { api, auth, operationLog } from '../../../app/services'
import { beijingDay } from '../../../common/data/calendar'
import { getErrorMessage } from '../../../common/data/http'
import type { StatisticsQuery } from '../../../common/data/models'
import { formatTime } from '../../../common/logic/query'
import { formatOperationTime, operationLabel } from '../../../common/logic/operationLog'
import { useStatistics } from '../../statistics/logic/useStatistics'
import StatisticsTrend from '../../statistics/components/StatisticsTrend.vue'
import { countEnabledWords, recentRange } from '../logic/overview'
import type { TrendRange } from '../logic/overview'

const rangeDays = ref<TrendRange>(7)
const router = useRouter()
const { data, loading, error, forbidden, run } = useStatistics(api.getStatistics, auth.version)
const enabledWords = shallowRef<number | null>(null)
const wordsLoading = ref(false)
const wordsError = ref('')
const updatedAt = ref('')
let wordsController: InstanceType<typeof globalThis.AbortController> | null = null
const today = beijingDay()
const todayActive = computed(() => data.value?.daily.at(-1)?.activeUsers ?? null)
const quickEntries = [
  { path: '/users', title: '用户管理', detail: '按账号或昵称查找并处理用户', icon: User },
  { path: '/posts', title: '动态管理', detail: '查看正文、媒体与标签并处理动态', icon: Document },
  { path: '/campus-entities', title: '条目审核', detail: '审核用户提交的菜品和老师', icon: Stamp },
  { path: '/sensitive-words', title: '敏感词管理', detail: '维护词条及其启用状态', icon: Warning },
  {
    path: '/hot-searches',
    title: '热搜管理',
    detail: '查看热搜榜并屏蔽或恢复词条',
    icon: TrendCharts,
  },
  {
    path: '/statistics',
    title: '统计概览',
    detail: '查看总量、每日数据与更长范围',
    icon: DataAnalysis,
  },
]

onMounted(() => void refreshAll())
onScopeDispose(() => wordsController?.abort())
watch(
  auth.version,
  () => {
    wordsController?.abort()
    wordsController = null
    wordsLoading.value = false
    enabledWords.value = null
    wordsError.value = ''
  },
  { flush: 'sync' },
)

/*
行为：读取启用中的敏感词数量。
实现：单独请求并记录更新时间，失败时保留提示，不影响统计区域。
*/
async function loadEnabledWords(): Promise<void> {
  wordsController?.abort()
  const current = new globalThis.AbortController()
  wordsController = current
  wordsLoading.value = true
  wordsError.value = ''
  try {
    const count = await countEnabledWords(api.listSensitiveWords, current.signal)
    if (current.signal.aborted) return
    enabledWords.value = count
  } catch (failure) {
    if (current.signal.aborted) return
    wordsError.value = getErrorMessage(failure)
  } finally {
    if (wordsController === current) {
      wordsLoading.value = false
      wordsController = null
    }
  }
}

/*
行为：按当前天数选择刷新趋势和词条数量。
实现：趋势查询失败由统计区域提示，更新时间只在成功后变化。
*/
async function refreshAll(): Promise<void> {
  const range: StatisticsQuery = recentRange(rangeDays.value, today)
  const statisticsRequest = run(range)
  await Promise.all([statisticsRequest, loadEnabledWords()])
  if (data.value || !wordsError.value) {
    updatedAt.value = formatOperationTime(new Date().toISOString(), today)
  }
}

/*
行为：切换趋势图显示的天数。
实现：沿用同一个统计查询入口，切换后重新读取对应范围。
*/
async function changeRange(days: TrendRange): Promise<void> {
  if (rangeDays.value === days) return
  rangeDays.value = days
  await refreshAll()
}
</script>

<template>
  <div class="page-heading">
    <div>
      <span class="eyebrow">WORKSPACE OVERVIEW</span>
      <h1>总览</h1>
      <p>登录后先查看平台状态、近期趋势和本次登录的管理操作。</p>
    </div>
    <div class="heading-actions">
      <el-button :icon="Refresh" :loading="loading" @click="refreshAll">刷新数据</el-button>
      <el-button type="primary" :icon="DataAnalysis" @click="router.push('/statistics')"
        >查看完整统计</el-button
      >
    </div>
  </div>

  <div v-if="error" class="query-feedback overview-feedback" role="alert">
    <el-alert :title="error" type="error" :closable="false" show-icon />
    <el-button v-if="!forbidden" :loading="loading" @click="refreshAll">重试</el-button>
  </div>

  <div class="kpi-grid" aria-label="关键指标">
    <article class="kpi-card">
      <h2>用户总数</h2>
      <strong>{{ data ? data.totals.userCount.toLocaleString('zh-CN') : '—' }}</strong>
      <span>已注册普通用户，含已禁用账号</span>
    </article>
    <article class="kpi-card">
      <h2>动态总数</h2>
      <strong>{{ data ? data.totals.postCount.toLocaleString('zh-CN') : '—' }}</strong>
      <span>当前可见动态</span>
    </article>
    <article class="kpi-card">
      <h2>今日活跃用户</h2>
      <strong>{{ todayActive === null ? '—' : todayActive.toLocaleString('zh-CN') }}</strong>
      <span>今天（北京时间）登录、发布、评分或评论的用户</span>
    </article>
    <article class="kpi-card">
      <h2>启用敏感词</h2>
      <strong v-if="wordsLoading">…</strong>
      <strong v-else>{{
        enabledWords === null ? '—' : enabledWords.toLocaleString('zh-CN')
      }}</strong>
      <span v-if="wordsError" class="kpi-warning">{{ wordsError }}</span>
      <span v-else-if="enabledWords === null">词条较多，请到敏感词管理查看</span>
      <span v-else>参与新提交内容的检查</span>
    </article>
  </div>

  <div class="overview-grid">
    <section class="list-panel overview-panel" :aria-busy="loading">
      <header class="overview-panel-heading">
        <div>
          <h2>内容与用户趋势</h2>
          <p>最近 {{ rangeDays }} 天的每日新增用户、发布动态与活跃用户。</p>
        </div>
        <el-radio-group
          :model-value="rangeDays"
          size="small"
          aria-label="趋势天数"
          @update:model-value="changeRange($event as TrendRange)"
        >
          <el-radio-button :value="7">近 7 天</el-radio-button>
          <el-radio-button :value="30">近 30 天</el-radio-button>
        </el-radio-group>
      </header>
      <template v-if="data">
        <StatisticsTrend :daily="data.daily" :height="290" />
        <p class="overview-note">
          活跃数据从
          {{ formatTime(data.trackingStartedAt) }}（北京时间）开始记录，起点之前的日期没有活跃数据。
        </p>
      </template>
      <el-empty v-else description="暂无趋势数据" :image-size="90" />
      <p v-if="updatedAt" class="overview-updated">数据已更新 {{ updatedAt }}</p>
    </section>

    <div class="overview-side">
      <section class="list-panel overview-panel">
        <h2>快捷操作</h2>
        <RouterLink
          v-for="entry in quickEntries"
          :key="entry.path"
          :to="entry.path"
          class="quick-entry"
        >
          <span class="quick-icon"
            ><el-icon><component :is="entry.icon" /></el-icon
          ></span>
          <span
            ><strong>{{ entry.title }}</strong
            ><small>{{ entry.detail }}</small></span
          >
        </RouterLink>
      </section>
      <section class="list-panel overview-panel">
        <h2>本次登录的管理操作</h2>
        <ul v-if="operationLog.entries.value.length" class="operation-list">
          <li v-for="entry in operationLog.entries.value.slice(0, 8)" :key="entry.id">
            <span class="operation-dot"></span>
            <div>
              <strong>{{ operationLabel(entry.action) }}</strong>
              <small>{{ entry.target }}</small>
            </div>
            <time>{{ formatOperationTime(entry.at, today) }}</time>
          </li>
        </ul>
        <el-empty v-else description="本次登录后还没有管理操作" :image-size="80" />
        <p class="overview-note">这里只显示当前浏览器标签页在本次登录中的操作，退出登录后清空。</p>
      </section>
    </div>
  </div>
</template>
