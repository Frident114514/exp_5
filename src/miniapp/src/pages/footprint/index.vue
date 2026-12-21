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
        <view>发布 {{ data.overview.postCount }} 条 · 活跃 {{ data.overview.activeDays }} 天</view>
        <view v-for="row in categories" :key="row.name" class="row">
          <text>{{ row.name }}</text><text>{{ row.count }} 条 · {{ row.percent }}%</text>
        </view>
      </view>
      <view class="section">
        <text class="section__title">发布趋势</text>
        <scroll-view scroll-y class="trend">
          <view v-for="point in data.trend" :key="point.date" class="row">
            <text>{{ point.date }}</text><text>{{ point.postCount }} 条</text>
          </view>
        </scroll-view>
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
import { computed, ref } from 'vue'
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
const categories = computed(() => {
  const o = data.value?.overview
  return o ? [
    { name: '纯文字', count: o.textCount, percent: Math.round(o.textRatio * 1000) / 10 },
    { name: '图片', count: o.imageCount, percent: Math.round(o.imageRatio * 1000) / 10 },
    { name: '视频', count: o.videoCount, percent: Math.round(o.videoRatio * 1000) / 10 },
  ] : []
})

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
.ranges, .row { display: flex; justify-content: space-between; margin-bottom: $space-sm; }
.trend { max-height: 480rpx; }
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
</style>
