<template>
  <view class="page">
    <view class="hero">
      <text class="hero__title">动态广场</text>
      <text class="hero__subtitle">推荐、最新、最热；按业务类型与参与状态筛选</text>
      <text v-if="status === 'ready' && items.length" class="hero__count">共 {{ total }} 条动态</text>
    </view>

    <!-- 独立搜索页入口（第三周 M03） -->
    <view class="search-entry" hover-class="search-entry--active" @tap="openSearch">
      <text class="search-entry__icon">🔍</text>
      <text class="search-entry__text">搜索动态、菜品或老师</text>
      <text class="search-entry__arrow">›</text>
    </view>

    <view class="rank-entry" hover-class="search-entry--active" @tap="openRankings">
      <text class="rank-entry__icon">🏆</text>
      <text class="rank-entry__text">校园榜单 · 十大热帖 / 菜品 / 老师</text>
      <text class="search-entry__arrow">›</text>
    </view>

    <!-- 排序：推荐 / 最新 / 最热（M02 week3 sort 参数） -->
    <view class="filters">
      <view class="filters__row">
        <text class="filters__label">排序</text>
        <view
          v-for="option in SORT_OPTIONS"
          :key="option.value"
          class="chip"
          :class="{ 'chip--active': sort === option.value }"
          @tap="selectSort(option.value)"
        >
          {{ option.label }}
        </view>
        <view
          class="chip"
          :class="{ 'chip--active': friendsOnly }"
          @tap="toggleFriendsOnly"
        >
          好友动态
        </view>
      </view>

      <!-- 业务类型：只列后端 kind 已定义的四类，二手/志愿/表白墙等待 M02 定类型 -->
      <view class="filters__row">
        <text class="filters__label">类型</text>
        <view
          v-for="option in KIND_OPTIONS"
          :key="option.value"
          class="chip"
          :class="{ 'chip--active': kind === option.value }"
          @tap="selectKind(option.value)"
        >
          {{ option.label }}
        </view>
      </view>

      <!-- 条件：待参与只对预约类有意义，未解决只对求助有意义 -->
      <view v-if="showConditionRow" class="filters__row">
        <text class="filters__label">条件</text>
        <view
          v-if="pendingAvailable"
          class="chip"
          :class="{ 'chip--active': pendingParticipation }"
          @tap="togglePending"
        >
          待参与
        </view>
        <view
          v-if="unresolvedAvailable"
          class="chip"
          :class="{ 'chip--active': unresolved }"
          @tap="toggleUnresolved"
        >
          未解决
        </view>
      </view>

      <!-- 业务状态：求助/失物/缺人各自的合法状态，随类型切换 -->
      <view v-if="businessOptions.length > 1" class="filters__row">
        <text class="filters__label">状态</text>
        <view
          v-for="option in businessOptions"
          :key="option.value"
          class="chip"
          :class="{ 'chip--active': businessStatus === option.value }"
          @tap="selectBusiness(option.value)"
        >
          {{ option.label }}
        </view>
      </view>
    </view>

    <!-- 首次加载：骨架屏 -->
    <view v-if="isFirstLoading" class="skeletons">
      <view v-for="n in 3" :key="n" class="skeleton">
        <view class="skeleton__head">
          <view class="skeleton__avatar"></view>
          <view class="skeleton__lines">
            <view class="skeleton__bar skeleton__bar--short"></view>
            <view class="skeleton__bar skeleton__bar--tiny"></view>
          </view>
        </view>
        <view class="skeleton__bar skeleton__bar--full"></view>
        <view class="skeleton__bar skeleton__bar--medium"></view>
        <view class="skeleton__media"></view>
      </view>
      <text class="skeletons__hint">正在加载动态…</text>
    </view>

    <StatePanel
      v-else-if="status === 'error'"
      variant="error"
      :description="errorMessage"
      action-text="重新加载"
      @action="onRetry"
    />

    <StatePanel
      v-else-if="isEmpty"
      variant="empty"
      :title="hasActiveFilter ? '没有符合条件的动态' : '还没有动态'"
      :description="hasActiveFilter ? '放宽筛选条件或换个类型试试' : '成为第一个发布动态的人吧'"
      :action-text="hasActiveFilter ? '清除筛选' : '刷新试试'"
      @action="hasActiveFilter ? resetFilters : onRetry"
    />

    <view v-else class="list">
      <FeedPostCard
        v-for="post in items"
        :key="post.id"
        :post="post"
        @open="openDetail"
        @author="openAuthor"
        @like="onLike"
        @rate="openRate"
        @comment="openComment"
      />

      <view class="list__footer">
        <text v-if="loadingMore" class="list__footer-text">正在加载更多…</text>
        <text v-else-if="loadMoreError" class="list__footer-retry" @tap="onLoadMore">
          {{ loadMoreError }}，点击重试
        </text>
        <text v-else-if="!hasMore" class="list__footer-text">没有更多了</text>
        <text v-else class="list__footer-text">上拉加载更多</text>
      </view>
    </view>

    <PostActionSheet
      :visible="sheetVisible"
      :mode="sheetMode"
      :post-id="sheetPostId"
      :initial-rating="sheetRating"
      @update:visible="sheetVisible = $event"
      @comment-created="onCommentCreated"
      @rating-updated="onRatingUpdated"
    />
  </view>
</template>

<script setup lang="ts">
/**
 * 动态广场 · 维护人：M05
 *
 * 筛选口径来自 M02 第三周契约（origin/feature/m02-week3 的 specs/contracts/m02-week3-feed.md）：
 *   sort=RECOMMENDED|LATEST|HOT、kind=NORMAL|HELP|HELP_WANTED|LOST_FOUND、
 *   pendingParticipation、unresolved、friendsOnly。
 * 组合限制：未解决只作用于求助；待参与只对预约类（缺人/失物）有意义；
 * 两者同时开启时服务端返回空，页面在切换类型时自动清理不适用的条件。
 *
 * 该分支未合入 main 前，服务端会忽略未知参数或返回 400，属“待联调”。
 */
import { computed, ref } from 'vue'
import { onLoad, onPullDownRefresh, onReachBottom, onShow } from '@dcloudio/uni-app'
import FeedPostCard from '@/components/FeedPostCard.vue'
import PostActionSheet from '@/components/PostActionSheet.vue'
import StatePanel from '@/components/StatePanel.vue'
import { usePostList } from '@/composables/usePostList.ts'
import { usePostInteractions } from '@/composables/usePostInteractions.ts'
import { authStore } from '@/stores/auth.ts'
import { openRoute, requireLogin } from '@/utils/navigate.ts'
import type { PostListQuery } from '@/api/posts.ts'
import type { FeedSort, PostKind, PostSummary } from '@/api/types.ts'

const SORT_OPTIONS: Array<{ label: string; value: FeedSort }> = [
  { label: '推荐', value: 'RECOMMENDED' },
  { label: '最新', value: 'LATEST' },
  { label: '最热', value: 'HOT' },
]

const KIND_OPTIONS: Array<{ label: string; value: PostKind | 'ALL' }> = [
  { label: '全部', value: 'ALL' },
  { label: '日常', value: 'NORMAL' },
  { label: '求助', value: 'HELP' },
  { label: '缺人', value: 'HELP_WANTED' },
  { label: '失物', value: 'LOST_FOUND' },
]

/** 各业务类型可用的状态筛选项（value 为接口 businessStatus）。 */
const BUSINESS_OPTIONS: Record<string, Array<{ label: string; value: string }>> = {
  HELP: [
    { label: '全部', value: '' },
    { label: '未解决', value: 'UNRESOLVED' },
    { label: '已解决', value: 'RESOLVED' },
  ],
  LOST_FOUND: [
    { label: '全部', value: '' },
    { label: '寻找中', value: 'OPEN' },
    { label: '已找回', value: 'RESOLVED' },
    { label: '已关闭', value: 'CLOSED' },
  ],
  HELP_WANTED: [
    { label: '全部', value: '' },
    { label: '招募中', value: 'OPEN' },
    { label: '已满员', value: 'FULL' },
    { label: '已结束', value: 'ENDED' },
  ],
}

const {
  status,
  items,
  total,
  hasMore,
  isEmpty,
  isFirstLoading,
  errorMessage,
  loadingMore,
  loadMoreError,
  loadFirstPage,
  loadNextPage,
} = usePostList()

const sort = ref<FeedSort>('LATEST')
const kind = ref<PostKind | 'ALL'>('ALL')
const pendingParticipation = ref(false)
const unresolved = ref(false)
const businessStatus = ref('')
const friendsOnly = ref(false)
const PENDING_FRIEND_FEED_KEY = 'moments.pendingFriendFeed'
const businessOptions = computed(() => BUSINESS_OPTIONS[kind.value] ?? [])

/** 待参与：只对预约类（缺人/失物）开放；全部类型下也允许，服务端只匹配有开放预约的动态。 */
const pendingAvailable = computed(() => kind.value === 'HELP_WANTED' || kind.value === 'LOST_FOUND' || kind.value === 'ALL')
/** 未解决：只对求助开放；全部类型下等价于只看未解决求助。 */
const unresolvedAvailable = computed(() => kind.value === 'HELP' || kind.value === 'ALL')
const showConditionRow = computed(() => pendingAvailable.value || unresolvedAvailable.value)

const hasActiveFilter = computed(
  () =>
    sort.value !== 'LATEST' ||
    kind.value !== 'ALL' ||
    pendingParticipation.value ||
    unresolved.value ||
    businessStatus.value !== '' ||
    friendsOnly.value,
)

function buildQuery(): PostListQuery {
  return {
    sort: sort.value,
    kind: kind.value === 'ALL' ? undefined : kind.value,
    businessStatus: businessStatus.value || undefined,
    pendingParticipation: pendingAvailable.value && pendingParticipation.value ? true : undefined,
    unresolved: unresolvedAvailable.value && unresolved.value ? true : undefined,
    friendsOnly: friendsOnly.value ? true : undefined,
  }
}

function reload(): void {
  void loadFirstPage(buildQuery())
}

function selectSort(value: FeedSort): void {
  if (sort.value === value) return
  sort.value = value
  reload()
}

function selectKind(value: PostKind | 'ALL'): void {
  if (kind.value === value) return
  kind.value = value
  // 切到不适用的类型时清理对应条件，避免把无效参数发给服务端
  if (!pendingAvailable.value) pendingParticipation.value = false
  if (!unresolvedAvailable.value) unresolved.value = false
  businessStatus.value = ''
  reload()
}

function selectBusiness(value: string): void {
  if (businessStatus.value === value) return
  businessStatus.value = value
  reload()
}

function toggleFriendsOnly(): void {
  if (!friendsOnly.value && !requireLogin()) return
  friendsOnly.value = !friendsOnly.value
  reload()
}

function togglePending(): void {
  pendingParticipation.value = !pendingParticipation.value
  reload()
}

function toggleUnresolved(): void {
  unresolved.value = !unresolved.value
  reload()
}

function resetFilters(): void {
  sort.value = 'LATEST'
  kind.value = 'ALL'
  pendingParticipation.value = false
  unresolved.value = false
  businessStatus.value = ''
  friendsOnly.value = false
  reload()
}

/* ---------- 卡片互动（第 4 周） ---------- */
function findPost(id: number): PostSummary | undefined {
  return items.value.find((item) => item.id === id)
}

const {
  sheetVisible,
  sheetMode,
  sheetPostId,
  sheetRating,
  onLike,
  openComment,
  openRate,
  onCommentCreated,
  onRatingUpdated,
  openAuthor,
} = usePostInteractions(findPost)

onLoad(() => {
  void loadFirstPage(buildQuery())
})

onShow(() => {
  // 作者主页/好友操作成功后带过来的“好友动态”入口，复用同一筛选，不另建关注列表。
  try {
    const pending = String(uni.getStorageSync(PENDING_FRIEND_FEED_KEY) || '')
    if (pending === '1' && authStore.isLoggedIn) {
      uni.removeStorageSync(PENDING_FRIEND_FEED_KEY)
      if (!friendsOnly.value) {
        friendsOnly.value = true
        reload()
      }
    }
  } catch {
    // 读取失败不影响广场正常浏览。
  }
})

onPullDownRefresh(async () => {
  await loadFirstPage(buildQuery())
  uni.stopPullDownRefresh()
})

onReachBottom(() => {
  void loadNextPage()
})

function onRetry(): void {
  reload()
}

function onLoadMore(): void {
  void loadNextPage()
}

function openDetail(id: number): void {
  uni.navigateTo({ url: '/pages/detail/index?id=' + id })
}

function openRankings(): void {
  openRoute('rankings')
}

function openSearch(): void {
  // 搜索已是底部 tab 页，必须用 switchTab（由 openRoute 统一判断）。
  openRoute('search')
}
</script>

<style scoped>
.page {
  min-height: 100vh;
  max-width: 1200px;
  margin: 0 auto;
  padding: 24rpx 28rpx 48rpx;
  background:
    radial-gradient(circle at 0% 0%, rgba(255, 143, 184, 0.18), transparent 40%),
    #fff7fa;
}

.hero {
  display: flex;
  flex-direction: column;
  padding: 8rpx 8rpx 20rpx;
}

.hero__title {
  font-size: 44rpx;
  font-weight: 700;
  color: #1b2130;
}

.hero__subtitle {
  margin-top: 8rpx;
  font-size: 24rpx;
  color: #8a93a5;
}

.hero__count {
  margin-top: 10rpx;
  font-size: 22rpx;
  color: #e75480;
}

.search-entry {
  display: flex;
  align-items: center;
  gap: 14rpx;
  padding: 20rpx 26rpx;
  border-radius: 999rpx;
  background: #ffffff;
  border: 1rpx solid #e4e9f3;
  box-shadow: 0 6rpx 22rpx rgba(30, 48, 82, 0.05);
}

.search-entry--active {
  background: #f8faff;
}

.search-entry__icon {
  font-size: 26rpx;
}

.search-entry__text {
  flex: 1;
  font-size: 26rpx;
  color: #9aa2b1;
}

.search-entry__arrow {
  font-size: 34rpx;
  color: #c2c8d4;
  line-height: 1;
}

.rank-entry{display:flex;align-items:center;gap:14rpx;margin-top:16rpx;padding:20rpx 26rpx;border-radius:22rpx;background:#fff;box-shadow:0 4rpx 16rpx rgba(214,51,108,.05)}
.rank-entry__icon{font-size:28rpx}
.rank-entry__text{flex:1;font-size:25rpx;color:#5a4a52}
.filters {
  margin-top: 20rpx;
  display: flex;
  flex-direction: column;
  gap: 14rpx;
  padding: 20rpx 22rpx;
  border-radius: 22rpx;
  background: #ffffff;
  box-shadow: 0 4rpx 18rpx rgba(28, 44, 76, 0.04);
}

.filters__row {
  display: flex;
  align-items: center;
  gap: 12rpx;
  flex-wrap: wrap;
}

.filters__label {
  flex: 0 0 auto;
  width: 52rpx;
  font-size: 22rpx;
  color: #8a93a5;
}

.chip {
  padding: 8rpx 22rpx;
  border-radius: 999rpx;
  background: #fdf1f5;
  font-size: 24rpx;
  color: #5a6477;
  line-height: 1.4;
}

.chip--active {
  background: linear-gradient(135deg, #ff8fb8, #ff5c93);
  color: #ffffff;
  font-weight: 600;
}

.list {
  display: flex;
  flex-direction: column;
  gap: 20rpx;
  margin-top: 22rpx;
}

.list__footer {
  display: flex;
  justify-content: center;
  padding: 24rpx 0 8rpx;
}

.list__footer-text {
  font-size: 22rpx;
  color: #a0a7b6;
}

.list__footer-retry {
  font-size: 22rpx;
  color: #e5484d;
}

.skeletons {
  display: flex;
  flex-direction: column;
  gap: 20rpx;
  margin-top: 22rpx;
}

.skeletons__hint {
  padding: 8rpx 0;
  text-align: center;
  font-size: 22rpx;
  color: #b6bcc8;
}

.skeleton {
  padding: 28rpx;
  background-color: #ffffff;
  border-radius: 20rpx;
}

.skeleton__head {
  display: flex;
  align-items: center;
}

.skeleton__avatar {
  width: 76rpx;
  height: 76rpx;
  border-radius: 50%;
  background-color: #eef0f4;
}

.skeleton__lines {
  flex: 1;
  margin-left: 18rpx;
}

.skeleton__bar {
  height: 22rpx;
  border-radius: 8rpx;
  background-color: #eef0f4;
}

.skeleton__bar--short {
  width: 30%;
}

.skeleton__bar--tiny {
  width: 20%;
  margin-top: 12rpx;
  height: 16rpx;
}

.skeleton__bar--full {
  width: 100%;
  margin-top: 26rpx;
}

.skeleton__bar--medium {
  width: 62%;
  margin-top: 14rpx;
}

.skeleton__media {
  margin-top: 22rpx;
  height: 220rpx;
  border-radius: 12rpx;
  background-color: #f2f4f8;
}

@media (min-width: 900px) {
  .list {
    display: grid;
    grid-template-columns: repeat(2, minmax(0, 1fr));
    align-items: start;
  }

  .list__footer {
    grid-column: 1 / -1;
  }
}
</style>
