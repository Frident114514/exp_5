<template>
  <view class="square">
    <view class="frame">
      <CampusCover scene="szu" title="拾光圈" :subtitle="dateLabel">
        <!-- 独立搜索页入口（第三周 M03） -->
        <view class="tools">
          <view class="glass search-entry tappable" role="button" @tap="openSearch">
            <image class="lens" src="/static/campus/lens.png" />搜索动态、菜品或老师
          </view>
          <view class="glass rank-entry tappable" role="button" @tap="openRankings">
            <image class="cup" src="/static/campus/cup.png" />校园榜单
          </view>
        </view>
      </CampusCover>
      <view class="content">
        <!-- 排序：推荐 / 最新 / 最热（M02 week3 sort 参数） -->
        <view class="sorts">
          <view v-for="option in SORT_OPTIONS" :key="option.value" class="tab"
            :class="{ 'tab--active': sort === option.value }" @tap="selectSort(option.value)">{{ option.label }}</view>
          <view class="friends" :class="{ 'friends--on': friendsOnly }" @tap="toggleFriendsOnly">只看好友</view>
          <view class="filter" :class="{ 'filter--on': filterText }" role="button" @tap="openFilters">
            <image class="filter-icon" src="/static/campus/filter.png" />筛选
          </view>
        </view>
        <!-- 业务类型：只列后端 kind 已定义的四类，二手/志愿/表白墙等待 M02 定类型 -->
        <view class="kinds">
          <view v-for="option in KIND_OPTIONS" :key="option.value" class="chip"
            :class="{ 'chip--active': kind === option.value }" @tap="selectKind(option.value)">{{ option.label }}</view>
        </view>
        <view v-if="filterText" class="applied" @tap="clearAdvanced">
          <text class="limit">{{ filterText }}</text><text>清除 ×</text>
        </view>
        <view v-if="filtering" class="modal" @tap="filtering = false">
          <view class="panel" @tap.stop>
            <view class="panel__head">筛选动态<image class="close" src="/static/campus/close.png" role="button" aria-label="关闭" @tap="filtering = false" /></view>
            <!-- 条件：待参与只对预约类有意义，未解决只对求助有意义 -->
            <!-- 业务状态：求助/失物/缺人各自的合法状态，随类型切换 -->
            <template v-if="conditions.length > 1">
              <text class="label">状态</text>
              <view class="options">
                <view v-for="option in conditions" :key="option.value" class="option" :class="{ 'chip--active': draft.condition === option.value }"
                  @tap="draft.condition = option.value">{{ option.label }}</view>
              </view>
            </template>
            <text class="label">标签</text>
            <input v-model="draft.tag" class="field" placeholder="输入一个标签，如 运动" :maxlength="32" confirm-type="done" />
            <text class="label">发布时间</text>
            <view class="dates">
              <picker mode="date" class="field" :value="draft.from || today" :end="draft.to || today" @change="draft.from = $event.detail.value">{{ draft.from || '开始日期' }}</picker>
              至
              <picker mode="date" class="field" :value="draft.to || today" :start="draft.from" :end="today" @change="draft.to = $event.detail.value">{{ draft.to || '结束日期' }}</picker>
            </view>
            <view class="buttons"><view class="reset" @tap="draft = blankFilter()">重置</view><view class="apply" @tap="applyFilters">查看动态</view></view>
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
          @action="hasActiveFilter ? resetFilters() : onRetry()"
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
            <text v-else-if="!hasMore" class="list__footer-text">已看完 {{ total }} 条动态</text>
            <text v-else class="list__footer-retry" @tap="onLoadMore">加载更多</text>
          </view>
        </view>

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
import { consumeDetailChanged } from '@/utils/detailRefresh.ts'
import CampusCover from '@/components/CampusCover.vue'
import { formatDate } from '@/utils/format.ts'
import FeedPostCard from '@/components/FeedPostCard.vue'
import PostActionSheet from '@/components/PostActionSheet.vue'
import StatePanel from '@/components/StatePanel.vue'
import { usePostList } from '@/composables/usePostList.ts'
import { usePostInteractions } from '@/composables/usePostInteractions.ts'
import { authStore } from '@/stores/auth.ts'
import { interestRevision } from '@/api/interests.ts'
import { openRoute, requireLogin } from '@/utils/navigate.ts'
import type { PostListQuery } from '@/api/posts.ts'
import type { FeedSort, PostKind, PostSummary } from '@/api/types.ts'

const SORT_OPTIONS: Array<{ label: string; value: FeedSort }> = [
  { label: '最新', value: 'LATEST' },
  { label: '推荐', value: 'RECOMMENDED' },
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
    { label: '已截止', value: 'DEADLINE_PASSED' },
    { label: '已关闭', value: 'CLOSED' },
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
const friendsOnly = ref(false)
const PENDING_FRIEND_FEED_KEY = 'moments.pendingFriendFeed'
const today = ref(formatDate(Date.now()))
const dateLabel = computed(() => {
  const day = new Date(today.value + 'T00:00:00Z').getUTCDay()
  return `${Number(today.value.slice(5, 7))}月${Number(today.value.slice(8))}日 · 星期${'日一二三四五六'[day]}`
})

const blankFilter = () => ({ condition: '', tag: '', from: '', to: '' })
const applied = ref(blankFilter())
const draft = ref(blankFilter())
const filtering = ref(false)
const conditions = computed(() => {
  const options = BUSINESS_OPTIONS[kind.value] ?? [{ label: '全部', value: '' }]
  if (kind.value === 'NORMAL' || kind.value === 'HELP') return options
  // 互斥条件共用一组选项，不允许“待参与”和“未解决”等矛盾条件同时提交。
  return [...options, { value: 'pending', label: '待参与' },
    ...(kind.value === 'ALL' ? [{ value: 'unresolved', label: '未解决' }] : [])]
})
const filterText = computed(() => {
  const { tag, condition, from, to } = applied.value
  const label = condition && conditions.value.find(item => item.value === condition)?.label
  const dates = from && to ? `${from} 至 ${to}` : from ? `${from} 起` : to ? `截至 ${to}` : ''
  return [label, tag && `#${tag}`, dates].filter(Boolean).join(' · ')
})
const hasActiveFilter = computed(() => sort.value !== 'LATEST' || kind.value !== 'ALL' || !!filterText.value || friendsOnly.value)

function openFilters(): void {
  draft.value = { ...applied.value }
  filtering.value = true
}

function applyFilters(): void {
  const { from, to } = draft.value
  if (from && to && from > to) {
    uni.showToast({ title: '开始日期不能晚于结束日期', icon: 'none' })
    return
  }
  applied.value = { ...draft.value, tag: draft.value.tag.trim().replace(/^#/, '').trim() }
  filtering.value = false
  reload()
}

function buildQuery(): PostListQuery {
  const { tag, from, to, condition } = applied.value
  return {
    sort: sort.value,
    kind: kind.value === 'ALL' ? undefined : kind.value,
    tag: tag || undefined,
    from: from || undefined,
    to: to || undefined,
    businessStatus: condition && !['pending', 'unresolved'].includes(condition) ? condition : undefined,
    pendingParticipation: condition === 'pending' || undefined,
    unresolved: condition === 'unresolved' || undefined,
    friendsOnly: friendsOnly.value || undefined,
  }
}

let loadedViewer: number | undefined
let loadedInterests = 0

function reload(): void {
  loadedViewer = authStore.user?.id
  loadedInterests = interestRevision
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
  if (applied.value.condition !== 'pending' || !conditions.value.some(item => item.value === 'pending')) {
    applied.value.condition = ''
  }
  reload()
}

function toggleFriendsOnly(): void {
  if (!friendsOnly.value && !requireLogin()) return
  friendsOnly.value = !friendsOnly.value
  reload()
}

function clearAdvanced(): void {
  applied.value = blankFilter()
  reload()
}

function resetFilters(): void {
  sort.value = 'LATEST'
  kind.value = 'ALL'
  friendsOnly.value = false
  clearAdvanced()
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

onLoad(reload)

onShow(() => {
  if (consumeDetailChanged()) reload()
  today.value = formatDate(Date.now())
  if (friendsOnly.value && !authStore.isLoggedIn) {
    friendsOnly.value = false
    reload()
  }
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
  if (sort.value === 'RECOMMENDED' &&
    (loadedViewer !== authStore.user?.id || loadedInterests !== interestRevision)) {
    reload()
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

function openDetail(postId: number): void {
  openRoute('detail', { postId })
}

function openRankings(): void {
  openRoute('rankings')
}

function openSearch(): void {
  // 搜索已是底部 tab 页，必须用 switchTab（由 openRoute 统一判断）。
  openRoute('search')
}
</script>

<style scoped lang="scss">
@import '../../styles/campus.scss';
.square { @include campus-page; }
.tools, .dates, .buttons, .options { display: flex; align-items: center; gap: 10px; }
.search-entry { flex: 1; min-width: 0; font-size: 13px; color: $muted; }
.rank-entry { padding: 0 15px; gap: 6px; font-size: $body; font-weight: 700; }
.cup { width: 20px; height: 20px; }
.sorts { justify-content: space-between; padding: 6px 3px 0; @include tabs; }
.friends, .filter { font-size: 13px; color: $muted; line-height: 40px; }
.friends { display: flex; align-items: center; gap: 5px; }
.friends::before { content: ''; width: 11px; height: 11px; border-radius: 50%; border: 1px solid #99adae; }
.friends--on::before { border-color: $accent; box-shadow: inset 0 0 0 2px $paper; background: $accent; }
.filter { display: flex; align-items: center; gap: 4px; }
.filter--on, .friends--on { color: $accent; font-weight: 600; }
.filter-icon { width: 17px; height: 17px; }
.kinds { display: flex; gap: 9px; padding: 12px 0 15px; }
.chip, .option { background: $surface; color: #506769; text-align: center; font-size: 13px; line-height: 33px; border-radius: 30px; }
.chip { flex: 1; }
.option { padding: 1px 15px; background: $mist; }
.chip--active { color: $surface; background: $ink; font-weight: 600; }
.applied { display: flex; align-items: center; justify-content: space-between; gap: 12px; padding: 0 4px 12px; color: $teal; font-size: 13px; }
.limit { flex: 1; min-width: 0; overflow-wrap: anywhere; }
.modal { font-size: $body; @include modal; }
.label { display: block; margin: 18px 0 9px; font-weight: 650; }
.options { flex-wrap: wrap; }
.field { height: 44px; line-height: 44px; background: $paper; border-radius: 12px; padding: 0 12px; font-size: $body; }
.dates { color: $muted; }
.dates .field { flex: 1; text-align: center; padding: 0; }
.buttons { margin-top: 28px; text-align: center; line-height: 46px; font-weight: 600; }
.reset, .apply { border-radius: 30px; }
.reset { flex: 1; background: $mist; }
.apply { flex: 2; background: $ink; color: $surface; }
.list, .skeletons { display: grid; grid-template-columns: minmax(0, 1fr); gap: 14px; }
.list__footer, .skeletons__hint { grid-column: 1 / -1; padding: 12px 0; text-align: center; color: $muted; font-size: $small; }
.list__footer-retry { color: $teal; padding: 12px 18px; }
.skeleton { @include panel; position: relative; height: 160px; padding: 18px 14px 0 37%; }
.skeleton__media { position: absolute; left: 10px; top: 10px; width: 30%; bottom: 10px; border-radius: 14px; background: $mist; }
.skeleton__bar { height: 14px; border-radius: 6px; margin-bottom: 14px; background: $mist; }
.skeleton__bar--short { width: 60%; }
.skeleton__bar--tiny { width: 25%; }
.skeleton__bar--medium { width: 80%; }
@media (max-width: 359px) { .search-entry { font-size: $small; } .rank-entry { padding: 0 10px; font-size: 13px; } .square .lens { margin: 0 5px 0 10px; } .tools { gap: 5px; } }
@media (min-width: 760px) {
  .content { display: grid; grid-template-columns: 1fr 1fr; column-gap: 48px; align-items: center; }
  .sorts { padding: 0 4px; }
  .kinds { padding: 12px 0; }
  .list, .skeletons, .applied, .content :deep(.state) { grid-column: 1 / -1; }
  .list, .skeletons { margin-top: 10px; }
  .list, .skeletons { grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 18px; }
}
</style>
