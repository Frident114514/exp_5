<script setup lang="ts">
import { DataAnalysis, Refresh, Search } from '@element-plus/icons-vue'
import { computed, onMounted, ref } from 'vue'

import { api, auth } from '../../../app/services'
import { beijingDay } from '../../../common/data/calendar'
import { getErrorMessage } from '../../../common/data/http'
import { formatTime } from '../../../common/logic/query'
import StatisticsTrend from '../components/StatisticsTrend.vue'
import { buildStatisticsQuery } from '../logic/statistics'
import { useStatistics } from '../logic/useStatistics'

const from = ref('')
const to = ref('')
const validation = ref('')
const { data, loading, error, forbidden, run } = useStatistics(api.getStatistics, auth.version)
const range = computed(() => {
  const first = data.value?.daily[0]?.date
  const last = data.value?.daily.at(-1)?.date
  return first && last ? (first === last ? first : `${first} 至 ${last}`) : ''
})
const trackingDay = computed(() =>
  data.value ? beijingDay(new Date(data.value.trackingStartedAt)) : '',
)
const metrics = [
  { key: 'userCount', title: '用户总数', detail: '已注册普通用户，含已禁用账号' },
  { key: 'postCount', title: '动态总数', detail: '当前可见动态' },
  { key: 'commentCount', title: '评论总数', detail: '当前可见评论' },
  { key: 'ratingCount', title: '评分总数', detail: '当前有效评分' },
] as const

onMounted(() => void run())

/*
行为：提交日期查询。
实现：先验证两个自然日，非法日期只提示，不发请求。
*/
function searchStatistics(): void {
  validation.value = ''
  try {
    void run(buildStatisticsQuery(from.value, to.value))
  } catch (failure) {
    validation.value = getErrorMessage(failure)
  }
}

/*
行为：恢复默认的最近 30 天。
实现：清空筛选字段并让后端按北京时间选择起止日。
*/
function resetStatistics(): void {
  from.value = ''
  to.value = ''
  searchStatistics()
}
</script>

<template>
  <div class="page-heading">
    <div>
      <span class="eyebrow">ACTIVITY OVERVIEW</span>
      <h1>统计概览</h1>
      <p>查看平台总量，以及指定日期内的新增与活跃趋势。</p>
    </div>
    <span class="page-icon"
      ><el-icon><DataAnalysis /></el-icon
    ></span>
  </div>
  <section class="filter-panel" aria-label="统计日期范围">
    <el-form label-position="top" class="statistics-filters" @submit.prevent="searchStatistics">
      <el-form-item label="开始日期">
        <el-date-picker
          :model-value="from"
          type="date"
          value-format="YYYY-MM-DD"
          placeholder="选择开始日期"
          @update:model-value="from = $event || ''"
        />
      </el-form-item>
      <el-form-item label="结束日期">
        <el-date-picker
          :model-value="to"
          type="date"
          value-format="YYYY-MM-DD"
          placeholder="选择结束日期"
          @update:model-value="to = $event || ''"
        />
      </el-form-item>
      <div class="filter-actions">
        <el-button type="primary" native-type="submit" :icon="Search">查询</el-button>
        <el-button :icon="Refresh" @click="resetStatistics">最近 30 天</el-button>
      </div>
    </el-form>
    <p class="statistics-note">按北京时间查询，包含起止日；单次最多 366 天。</p>
    <el-alert
      v-if="validation"
      :title="validation"
      type="warning"
      :closable="false"
      show-icon
      class="filter-error"
    />
  </section>

  <div v-if="error" class="statistics-feedback" role="alert">
    <el-alert
      :title="error"
      :description="data ? '下方为上次成功查询的统计。' : undefined"
      type="error"
      :closable="false"
      show-icon
    />
    <el-button v-if="!forbidden" @click="run()">重试</el-button>
  </div>
  <p v-if="loading" class="statistics-note" role="status">正在查询统计…</p>

  <template v-if="data">
    <div class="statistics-cards" aria-label="当前总量">
      <article v-for="metric in metrics" :key="metric.key" class="list-panel statistics-card">
        <h2>{{ metric.title }}</h2>
        <strong>{{ data.totals[metric.key].toLocaleString('zh-CN') }}</strong>
        <span>{{ metric.detail }}</span>
      </article>
    </div>
    <p class="statistics-note">总量不随日期筛选变化；每日新增量仍包含后来禁用或删除的记录。</p>
    <section class="list-panel statistics-panel" :aria-busy="loading">
      <h2>每日趋势</h2>
      <p v-if="range" class="statistics-range">统计日期：{{ range }}（北京时间）</p>
      <p class="statistics-note">
        每日活跃用户：当天成功登录、发布或编辑动态、评分或评论的去重普通用户。
      </p>
      <p class="statistics-note">
        活跃数据从 {{ formatTime(data.trackingStartedAt) }}（北京时间）开始记录，当天可能不完整。
        起点前显示「未统计」，图中留空；有记录但无人活跃的日期显示 0。
      </p>
      <template v-if="data.daily.length">
        <StatisticsTrend :daily="data.daily" />
        <details class="statistics-data">
          <summary>查看每日数据</summary>
          <el-table :data="data.daily" max-height="420" class="management-table" row-key="date">
            <el-table-column prop="date" label="日期" min-width="126" />
            <el-table-column prop="newUsers" label="新增用户" min-width="94" />
            <el-table-column prop="newPosts" label="发布动态" min-width="94" />
            <el-table-column label="每日活跃用户" min-width="126">
              <template #default="{ row }">
                {{ row.activeUsers ?? '未统计' }}
                <small v-if="row.date === trackingDay" class="muted">（可能不完整）</small>
              </template>
            </el-table-column>
          </el-table>
        </details>
      </template>
      <el-empty v-else description="所选范围暂无每日统计数据" :image-size="100" />
    </section>
  </template>
</template>

<style scoped>
.statistics-filters,
.statistics-feedback {
  display: flex;
  align-items: flex-end;
  gap: 14px;
  flex-wrap: wrap;
}
.statistics-filters :deep(.el-form-item) {
  margin-bottom: 0;
}
.statistics-note,
.statistics-range {
  margin: 10px 0;
  color: var(--el-text-color-secondary);
  font-size: 13px;
}
.statistics-feedback {
  flex-wrap: nowrap;
  align-items: center;
  margin: 0 0 16px;
}
.statistics-cards {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(155px, 1fr));
  gap: 14px;
}
.statistics-card,
.statistics-panel {
  padding: 20px;
  min-width: 0;
}
.statistics-card {
  display: grid;
  gap: 6px;
}
.statistics-card h2,
.statistics-panel h2 {
  font-size: 15px;
}
.statistics-card strong {
  color: var(--el-color-primary);
  font-size: 28px;
  overflow-wrap: anywhere;
}
.statistics-card span {
  color: var(--el-text-color-secondary);
  font-size: 12px;
}
.statistics-data summary {
  cursor: pointer;
  color: var(--el-color-primary);
  padding: 12px 0;
}
</style>
