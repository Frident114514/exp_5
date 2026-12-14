<template>
  <view class="rank">
    <view class="tabs">
      <view v-for="t in TABS" :key="t.key" class="tabs__item" :class="{ 'tabs__item--active': tab === t.key }" @tap="switchTab(t.key)">
        {{ t.label }}
      </view>
    </view>

    <StatePanel v-if="loading" variant="loading" description="正在加载榜单…" />
    <StatePanel v-else-if="errorMessage" variant="error" :description="errorMessage" action-text="重新加载" @action="reload" />

    <template v-else-if="tab === 'weekly'">
      <view class="head">
        <text class="head__title">本周十大热帖</text>
        <text v-if="week" class="head__sub">{{ week.weekStart }} ~ {{ week.weekEnd }}</text>
      </view>
      <StatePanel v-if="!week || week.items.length === 0" variant="empty" title="本周还没有上榜动态" description="点赞、评论、评分都会计入热度" />
      <view v-else class="list">
        <view v-for="item in week.items" :key="item.postId" class="row" hover-class="row--active" @tap="openPost(item.postId)">
          <text class="row__rank" :class="{ 'row__rank--top': item.rank <= 3 }">{{ item.rank }}</text>
          <view class="row__body">
            <text class="row__title">动态 #{{ item.postId }}</text>
            <text class="row__meta">热度 {{ item.score }}</text>
          </view>
          <text class="row__arrow">›</text>
        </view>
      </view>
      <text class="tip">周榜按本周有效点赞 +1、评论 +1、评分折算计分，每人每帖最多 +2</text>
    </template>

    <template v-else>
      <view class="types">
        <view class="type" :class="{ 'type--active': direction === 'RED' }" @tap="setDirection('RED')">红榜</view>
        <view class="type" :class="{ 'type--active': direction === 'BLACK' }" @tap="setDirection('BLACK')">黑榜</view>
      </view>
      <StatePanel v-if="campusItems.length === 0" variant="empty" title="榜单暂无条目" description="至少 5 位用户评分后才进入正式榜" />
      <view v-else class="list">
        <view v-for="item in campusItems" :key="item.entity.id" class="row" hover-class="row--active" @tap="openEntity(item.entity.id)">
          <text class="row__rank" :class="{ 'row__rank--top': item.rank <= 3 }">{{ item.rank }}</text>
          <view class="row__body">
            <text class="row__title">{{ item.entity.name }}</text>
            <text class="row__meta">
              综合 {{ item.contributionAverage.toFixed(2) }} · 评分 {{ item.ratingAverage ?? '—' }}（{{ item.ratingCount }} 人）
              <text v-if="item.rankChange"> · 名次 {{ item.rankChange > 0 ? '↑' : '↓' }}{{ Math.abs(item.rankChange) }}</text>
            </text>
            <text v-if="item.entity.rankingEligible === false" class="row__warn">评价不足</text>
          </view>
          <text class="row__arrow">›</text>
        </view>
      </view>
    </template>
  </view>
</template>

<script setup lang="ts">
/**
 * 校园榜单 · 维护人：M05
 * 契约：specs/contracts/m04-campus-rankings.md
 *   GET /rankings/posts/weekly        本周十大热帖
 *   GET /rankings/campus?type&direction 菜品/老师红黑榜
 * 前端只展示服务端口径，不自行算分或调名次。
 */
import { ref } from 'vue'
import { onLoad } from '@dcloudio/uni-app'
import StatePanel from '@/components/StatePanel.vue'
import { getCampusRank, getWeeklyPostRank } from '@/api/campus.ts'
import type { CampusDirection, CampusEntityType, CampusRankItem, WeeklyPostRank } from '@/api/campus.ts'
import { describeError } from '@/api/errors.ts'
import { toastInfo } from '@/utils/feedback.ts'

type Tab = 'weekly' | 'dish' | 'teacher'

const TABS: Array<{ key: Tab; label: string }> = [
  { key: 'weekly', label: '热帖榜' },
  { key: 'dish', label: '菜品榜' },
  { key: 'teacher', label: '老师榜' },
]

const tab = ref<Tab>('weekly')
const direction = ref<CampusDirection>('RED')
const week = ref<WeeklyPostRank | null>(null)
const campusItems = ref<CampusRankItem[]>([])
const loading = ref(false)
const errorMessage = ref('')

function typeOf(): CampusEntityType {
  return tab.value === 'teacher' ? 'TEACHER' : 'DISH'
}

async function load(): Promise<void> {
  loading.value = true
  errorMessage.value = ''
  try {
    if (tab.value === 'weekly') {
      week.value = await getWeeklyPostRank()
    } else {
      const result = await getCampusRank(typeOf(), direction.value, { page: 1, pageSize: 20 })
      campusItems.value = result.items
    }
  } catch (error) {
    errorMessage.value = describeError(error)
  } finally {
    loading.value = false
  }
}

function reload(): void {
  void load()
}

function switchTab(next: Tab): void {
  if (tab.value === next) return
  tab.value = next
  campusItems.value = []
  void load()
}

function setDirection(next: CampusDirection): void {
  if (direction.value === next) return
  direction.value = next
  void load()
}

function openPost(postId: number): void {
  uni.navigateTo({ url: '/pages/detail/index?id=' + postId })
}

function openEntity(entityId: number): void {
  uni.navigateTo({ url: '/pages/entity/index?id=' + entityId })
}

onLoad(() => {
  void load()
})
</script>

<style scoped>
.rank { min-height: 100vh; padding: 24rpx 28rpx 60rpx; background: #fff7fa; }
.tabs { display: flex; gap: 10rpx; padding: 8rpx; border-radius: 999rpx; background: #fff; box-shadow: 0 6rpx 20rpx rgba(214, 51, 108, 0.06); }
.tabs__item { flex: 1; padding: 14rpx 0; border-radius: 999rpx; text-align: center; font-size: 25rpx; color: #7b6a72; }
.tabs__item--active { background: linear-gradient(135deg, #ff8fb8, #ff5c93); color: #fff; font-weight: 600; }
.head { display: flex; flex-direction: column; padding: 26rpx 6rpx 12rpx; }
.head__title { font-size: 34rpx; font-weight: 700; color: #1b2130; }
.head__sub { margin-top: 6rpx; font-size: 21rpx; color: #9b8b93; }
.types { display: flex; gap: 12rpx; padding: 24rpx 0 8rpx; }
.type { padding: 10rpx 30rpx; border-radius: 999rpx; background: #fff; font-size: 24rpx; color: #7b6a72; }
.type--active { background: #ff5c93; color: #fff; font-weight: 600; }
.list { display: flex; flex-direction: column; gap: 14rpx; margin-top: 16rpx; }
.row { display: flex; align-items: center; gap: 18rpx; padding: 24rpx; border-radius: 20rpx; background: #fff; box-shadow: 0 4rpx 16rpx rgba(214, 51, 108, 0.05); }
.row--active { background: #fffafc; }
.row__rank { flex: 0 0 auto; width: 52rpx; text-align: center; font-size: 30rpx; font-weight: 700; color: #c2aab4; }
.row__rank--top { color: #ff5c93; }
.row__body { flex: 1; min-width: 0; display: flex; flex-direction: column; }
.row__title { font-size: 28rpx; font-weight: 600; color: #2a2630; }
.row__meta { margin-top: 6rpx; font-size: 21rpx; color: #9b8b93; }
.row__warn { margin-top: 4rpx; font-size: 20rpx; color: #b26a00; }
.row__arrow { font-size: 34rpx; color: #e8c9d5; }
.tip { display: block; margin-top: 22rpx; padding: 0 6rpx; font-size: 20rpx; line-height: 1.6; color: #a08b94; }
</style>
