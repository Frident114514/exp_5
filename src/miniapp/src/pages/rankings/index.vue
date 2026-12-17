<template>
  <view class="rank">
    <view class="tabs">
      <view
        v-for="t in TABS"
        :key="t.key"
        class="tabs__item"
        :class="{ 'tabs__item--active': tab === t.key }"
        @tap="switchTab(t.key)"
      >
        {{ t.label }}
      </view>
    </view>

    <StatePanel v-if="loading" variant="loading" description="正在加载榜单…" />
    <StatePanel v-else-if="errorMessage" variant="error" :description="errorMessage" action-text="重新加载" @action="reload" />

    <template v-else-if="tab === 'weekly'">
      <view class="head">
        <text class="head__title">十大热帖</text>
        <text v-if="week" class="head__sub">本周 {{ (week.weekStart ?? '').slice(5) }} ~ {{ (week.weekEnd ?? '').slice(5) }}</text>
      </view>
      <StatePanel
        v-if="!week || week.items.length === 0"
        variant="empty"
        title="本周还没有上榜动态"
        description="点赞、评论、评分都会计入热度"
      />
      <view v-else class="list">
        <view v-for="item in week.items" :key="item.postId" class="row" hover-class="row--active" @tap="openPost(item.postId)">
          <text class="row__rank" :class="{ 'row__rank--top': item.rank <= 3 }">{{ item.rank }}</text>
          <view class="row__body">
            <text class="row__title">查看热帖</text>
            <text class="row__meta">热度 {{ item.score }}</text>
          </view>
          <text class="row__arrow">›</text>
        </view>
      </view>
      <text class="tip">按本周有效点赞、评论、评分折算热度排名，同分按发布时间排序</text>
    </template>

    <template v-else-if="tab === 'hot'">
      <view class="head">
        <text class="head__title">本周热搜</text>
        <text class="head__sub">{{ hotWeekText }}</text>
      </view>
      <StatePanel
        v-if="!hot || hot.items.length === 0"
        variant="empty"
        title="本周还没有热搜"
        description="大家搜索的词会按自然周统计在这里"
      />
      <view v-else class="list">
        <view v-for="term in hot.items" :key="term.rank" class="row" hover-class="row--active" @tap="openHotTerm(term.term)">
          <text class="row__rank" :class="{ 'row__rank--top': term.rank <= 3 }">{{ term.rank }}</text>
          <view class="row__body">
            <text class="row__title">{{ term.term }}</text>
            <text class="row__meta">热度 {{ term.heatCount }}</text>
          </view>
          <text class="row__arrow">›</text>
        </view>
      </view>
      <text class="tip">少于 10 条按实际条数展示；同一账号同一词每自然周只计 1 次热度</text>
    </template>

    <template v-else>
      <view class="types">
        <view class="type" :class="{ 'type--active': direction === 'RED' }" @tap="setDirection('RED')">红榜</view>
        <view class="type" :class="{ 'type--active': direction === 'BLACK' }" @tap="setDirection('BLACK')">黑榜</view>
      </view>
      <StatePanel
        v-if="campusItems.length === 0"
        variant="empty"
        title="榜单暂无条目"
        description="至少 5 位用户评分后才进入正式榜"
      />
      <view v-else class="list">
        <view v-for="item in campusItems" :key="item.entity.id" class="row" hover-class="row--active" @tap="openEntity(item.entity.id)">
          <text class="row__rank" :class="{ 'row__rank--top': item.rank <= 3 }">{{ item.rank }}</text>
          <view class="row__body">
            <text class="row__title">{{ item.entity.name }}</text>
            <text class="row__meta">
              综合 {{ item.contributionAverage.toFixed(2) }} · 评分 {{ item.ratingAverage ?? '—' }}（{{ item.ratingCount }} 人）
              <text v-if="item.rankChange"> · 名次 {{ item.rankChange > 0 ? '↑' : '↓' }}{{ Math.abs(item.rankChange) }}</text>
            </text>
          </view>
          <text class="row__arrow">›</text>
        </view>
      </view>

      <view v-if="belowThreshold.length" class="below">
        <text class="below__title">评价人数不足，暂未入榜</text>
        <text class="below__hint">仍可查看、点赞、评论与评分，达到 5 名评分用户后自动参榜</text>
        <view v-for="entity in belowThreshold" :key="entity.id" class="row" hover-class="row--active" @tap="openEntity(entity.id)">
          <text class="row__rank row__rank--muted">—</text>
          <view class="row__body">
            <text class="row__title">{{ entity.name }}</text>
            <text class="row__meta">{{ ratingCountOf(entity) }} 人评分 · 暂未入榜</text>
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
 *   GET /rankings/posts/weekly          本周十大热帖
 *   GET /rankings/campus?type&direction 菜品/老师红黑榜（自然月）
 *   GET /search/hot                    本周热搜
 * 前端只展示服务端口径，不自行算分或调名次。
 */
import { computed, ref } from 'vue'
import { onLoad } from '@dcloudio/uni-app'
import StatePanel from '@/components/StatePanel.vue'
import { getCampusRank, getWeeklyPostRank, listCampusEntities } from '@/api/campus.ts'
import type { CampusDirection, CampusEntity, CampusEntityType, CampusRankItem, WeeklyPostRank } from '@/api/campus.ts'
import { getHotSearch } from '@/api/search.ts'
import type { HotSearchResult } from '@/api/types.ts'
import { describeError } from '@/api/errors.ts'

type Tab = 'weekly' | 'dish' | 'teacher' | 'hot'

const TABS: Array<{ key: Tab; label: string }> = [
  { key: 'weekly', label: '热帖' },
  { key: 'dish', label: '菜品' },
  { key: 'teacher', label: '老师' },
  { key: 'hot', label: '热搜' },
]

const PENDING_SEARCH_KEY = 'moments.pendingSearch'

const tab = ref<Tab>('weekly')
const direction = ref<CampusDirection>('RED')
const week = ref<WeeklyPostRank | null>(null)
const hot = ref<HotSearchResult | null>(null)
const campusItems = ref<CampusRankItem[]>([])
const belowThreshold = ref<CampusEntity[]>([])
const loading = ref(false)
const errorMessage = ref('')

const hotWeekText = computed(() => {
  const current = hot.value
  if (!current) return ''
  const start = (current.windowStartDate ?? '').slice(5)
  const end = (current.windowEndDate ?? '').slice(5)
  return start && end ? `${start} ~ ${end}` : '按自然周统计'
})

function typeOf(): CampusEntityType {
  return tab.value === 'teacher' ? 'TEACHER' : 'DISH'
}

function ratingCountOf(entity: CampusEntity): number {
  return entity.rating?.count ?? entity.ratingCount ?? 0
}

async function load(): Promise<void> {
  loading.value = true
  errorMessage.value = ''
  try {
    if (tab.value === 'weekly') {
      week.value = await getWeeklyPostRank()
    } else if (tab.value === 'hot') {
      hot.value = await getHotSearch()
    } else {
      const ranked = await getCampusRank(typeOf(), direction.value, { page: 1, pageSize: 20 })
      campusItems.value = ranked.items
      const rankedIds = new Set(ranked.items.map((item) => item.entity.id))
      try {
        const entities = await listCampusEntities(typeOf(), { page: 1, pageSize: 50 })
        belowThreshold.value = (entities.items ?? []).filter(
          (entity) => !rankedIds.has(entity.id) && ratingCountOf(entity) < 5,
        )
      } catch {
        // 条目列表不可用时只展示正式榜，不影响榜单主体
        belowThreshold.value = []
      }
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
  belowThreshold.value = []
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

function openHotTerm(term: string): void {
  try {
    uni.setStorageSync(PENDING_SEARCH_KEY, term)
  } catch {
    // 存储失败时只跳到搜索页
  }
  uni.switchTab({ url: '/pages/search/index' })
}

onLoad(() => {
  void load()
})
</script>

<style scoped>
.rank {
  min-height: 100vh;
  max-width: 960px;
  margin: 0 auto;
  padding: 24rpx 28rpx 60rpx;
  background: #fff7fa;
}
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
.row__rank--muted { color: #c2c8d4; }
.row__body { flex: 1; min-width: 0; display: flex; flex-direction: column; }
.row__title { font-size: 28rpx; font-weight: 600; color: #2a2630; }
.row__meta { margin-top: 6rpx; font-size: 21rpx; color: #9b8b93; }
.row__arrow { font-size: 34rpx; color: #e8c9d5; }
.tip { display: block; margin-top: 22rpx; padding: 0 6rpx; font-size: 20rpx; line-height: 1.6; color: #a08b94; }
.below { margin-top: 30rpx; }
.below__title { display: block; font-size: 27rpx; font-weight: 600; color: #2a2630; }
.below__hint { display: block; margin: 6rpx 0 14rpx; font-size: 21rpx; color: #9b8b93; line-height: 1.5; }
</style>
