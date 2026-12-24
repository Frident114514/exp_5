<template>
  <view class="page">
    <AppHeader eyebrow="个人档案" title="创作足迹" description="回看一段时间里的发布、标签与社区互动。" />
    <view class="ranges">
      <button v-for="option in ranges" :key="option.key" size="mini"
        :class="{ selected: option.key === range }" @tap="load(option.key)">
        {{ option.label }}
      </button>
    </view>
    <view class="section__desc">按北京时间统计当前公开的动态</view>
    <view v-if="loading" class="section">正在读取创作足迹…</view>
    <view v-else-if="!data" class="section">
      暂时无法读取创作足迹
      <AppButton type="secondary" @click="load(range)">重试</AppButton>
    </view>
    <view v-else-if="!data.overview.postCount" class="section">
      这段时间还没有公开动态
      <AppButton @click="openRoute('publish')">发布动态</AppButton>
    </view>
    <template v-else>
      <view class="section">
        <text class="section__title">发布概况</text>
        <view class="chart-summary">发布 <text>{{ data.overview.postCount }}</text> 条 <view class="summary-dot" /> 活跃 <text>{{ data.overview.activeDays }}</text> 天</view>
        <canvas canvas-id="footprint-pie" class="pie-canvas" :style="pieStyle" :width="canvasWidth" :height="pieHeight" />
        <view class="legend">
          <view v-for="row in categories" :key="row.name" class="legend__item">
            <view class="legend__name"><view class="legend__swatch" :style="{ background: row.color }" />{{ row.name }}</view>
            <text class="legend__value">{{ row.count }} 条 <text class="legend__percent">{{ row.percent }}%</text></text>
          </view>
        </view>
      </view>
      <view class="section">
        <text class="section__title">发布趋势</text>
        <view class="chart-caption">按{{ range === 'ALL' ? '月' : '日' }}统计发布数量</view>
        <canvas canvas-id="footprint-trend" class="trend-canvas" :style="trendStyle" :width="canvasWidth" :height="trendHeight" />
      </view>
      <view class="section">
        <text class="section__title">常用标签 · 前五</text>
        <view v-if="!data.topTags.length">暂无标签</view>
        <view v-for="tag in data.topTags" :key="tag.name" class="row">
          <text>#{{ tag.name }}</text><text>{{ tag.postCount }} 条</text>
        </view>
      </view>
      <view class="section">
        <text class="section__title">收到的互动</text>
        <view>{{ data.interactions.totalLikes }} 次点赞 · {{ data.interactions.totalComments }} 条评论</view>
        <view v-if="data.interactions.rating.count">
          平均 {{ data.interactions.rating.average }} 分 · {{ data.interactions.rating.count }} 次评分
        </view>
        <view v-else>暂无评分</view>
      </view>
    </template>
  </view>
</template>

<script setup lang="ts">
import AppHeader from '@/components/AppHeader.vue'
import AppButton from '@/components/AppButton.vue'
import { computed, nextTick, ref, watch } from 'vue'
import { onShow } from '@dcloudio/uni-app'
import { get } from '@/api/http'
import { requireLogin, openRoute } from '@/utils/navigate'
import { authStore } from '@/stores/auth'

const ranges = [
  { key: 'WEEK', label: '本周' },
  { key: 'MONTH', label: '本月' },
  { key: 'ALL', label: '全部' },
] as const
type Period = typeof ranges[number]['key']
interface Footprint {
  overview: {
    postCount: number
    activeDays: number
    textCount: number
    textRatio: number
    imageCount: number
    imageRatio: number
    videoCount: number
    videoRatio: number
  }
  trend: { date: string, postCount: number }[]
  topTags: { name: string, postCount: number }[]
  interactions: { totalLikes: number, totalComments: number, rating: { average: number | null, count: number } }
}

const range = ref<Period>('WEEK')
const data = ref<Footprint>()
const loading = ref(true)
const canvasWidth = Math.max(280, uni.getSystemInfoSync().windowWidth - 76)
const pieHeight = 204
const trendHeight = 228
const pieStyle = { width: `${canvasWidth}px`, height: `${pieHeight}px` }
const trendStyle = { width: `${canvasWidth}px`, height: `${trendHeight}px` }
const chartColors = ['#17847b', '#ef8062', '#e6b957']
const categories = computed(() => {
  const o = data.value?.overview
  return o ? [
    { name: '纯文字', count: o.textCount, percent: Math.round(o.textRatio * 1000) / 10, color: chartColors[0] },
    { name: '图片', count: o.imageCount, percent: Math.round(o.imageRatio * 1000) / 10, color: chartColors[1] },
    { name: '视频', count: o.videoCount, percent: Math.round(o.videoRatio * 1000) / 10, color: chartColors[2] },
  ] : []
})

function drawCharts(): void {
  if (!data.value?.overview.postCount) return
  const pie = uni.createCanvasContext('footprint-pie')
  const cx = canvasWidth / 2
  const cy = 100
  const radius = 82
  let angle = -Math.PI / 2
  for (const item of categories.value) {
    if (item.count <= 0) continue
    const next = angle + Math.PI * 2 * item.count / data.value.overview.postCount
    pie.beginPath()
    pie.moveTo(cx, cy)
    pie.arc(cx, cy, radius, angle, next)
    pie.closePath()
    pie.setFillStyle(item.color)
    pie.fill()
    angle = next
  }
  pie.draw()

  const trend = uni.createCanvasContext('footprint-trend')
  const points = data.value.trend
  const left = 30
  const right = canvasWidth - 12
  const top = 24
  const bottom = trendHeight - 42
  const plotHeight = bottom - top
  const maxValue = Math.max(1, ...points.map(point => point.postCount))
  trend.setStrokeStyle('#e8efee')
  trend.setLineWidth(1)
  for (let line = 0; line <= 3; line++) {
    const y = top + plotHeight * line / 3
    trend.beginPath()
    trend.moveTo(left, y)
    trend.lineTo(right, y)
    trend.stroke()
  }
  const slot = points.length ? (right - left) / points.length : right - left
  const barWidth = Math.max(3, Math.min(18, slot * 0.62))
  points.forEach((point, index) => {
    const barHeight = point.postCount ? Math.max(3, plotHeight * point.postCount / maxValue) : 0
    const x = left + index * slot + (slot - barWidth) / 2
    if (barHeight) {
      trend.setFillStyle(point.postCount === maxValue ? '#e9785d' : '#278e83')
      trend.fillRect(x, bottom - barHeight, barWidth, barHeight)
      if (slot >= 22) {
        trend.setFillStyle('#536e70')
        trend.setFontSize(11)
        trend.setTextAlign('center')
        trend.fillText(String(point.postCount), x + barWidth / 2, bottom - barHeight - 6)
      }
    }
    const every = points.length <= 8 ? 1 : points.length <= 16 ? 2 : points.length <= 32 ? 5 : Math.ceil(points.length / 7)
    if (index % every === 0 || index === points.length - 1) {
      const label = range.value === 'ALL' ? point.date.slice(2) : point.date.slice(5).replace('-', '/')
      trend.setFillStyle('#789091')
      trend.setFontSize(10)
      trend.setTextAlign('center')
      trend.fillText(label, x + barWidth / 2, bottom + 20)
    }
  })
  trend.draw()
}

watch([data, range], () => { void nextTick(drawCharts) }, { flush: 'post' })

let version = 0
onShow(() => { void load(range.value) })
async function load(period: Period) {
  const request = ++version
  data.value = undefined
  range.value = period
  loading.value = true
  if (!requireLogin()) return
  const token = authStore.token
  try {
    const result = await get<Footprint>('/users/me/creation-footprint', { range: period })
    if (request === version && token === authStore.token) data.value = result
  } catch {
    // 保持当前范围，提供重试入口。
  } finally {
    if (request === version) loading.value = false
  }
}
</script>

<style scoped lang="scss">
.ranges { display: flex; justify-content: space-between; margin-bottom: $space-sm; }
.ranges {
  @include card($space-xs);
  border-radius: $radius-pill;
  button {
    flex: 1;
    padding: 12rpx 0;
    background: transparent;
    font-size: $font-size-body;
    color: $text-secondary;
    border-radius: $radius-pill;
  }
  .selected { background: var(--brand-gradient); color: $text-inverse; }
}
.page > .section__desc { margin: $space-md 0; font-size: $font-size-caption; }
.chart-summary { display: flex; align-items: center; gap: 8rpx; margin-top: 8rpx; color: $text-secondary; font-size: $font-size-caption; }
.chart-summary text { color: $text-primary; font-size: $font-size-subtitle; font-weight: 700; font-variant-numeric: tabular-nums; }
.summary-dot { width: 8rpx; height: 8rpx; margin: 0 8rpx; border-radius: 50%; background: #e6b957; }
.pie-canvas { display: block; margin: 4rpx auto 2rpx; }
.legend { display: flex; flex-direction: column; gap: 15rpx; padding: 4rpx 4rpx 8rpx; }
.legend__item, .legend__name { display: flex; align-items: center; }
.legend__item { justify-content: space-between; color: $text-secondary; font-size: $font-size-caption; }
.legend__name { gap: 12rpx; }
.legend__swatch { width: 15rpx; height: 15rpx; border-radius: 5rpx; }
.legend__value { color: $text-primary; font-variant-numeric: tabular-nums; }
.legend__percent { margin-left: 15rpx; color: $text-tertiary; }
.chart-caption { margin: 5rpx 0 0; color: $text-tertiary; font-size: $font-size-caption; }
.trend-canvas { display: block; margin: 5rpx auto 0; }
</style>
