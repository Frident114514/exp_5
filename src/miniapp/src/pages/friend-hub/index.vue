<template>
  <view class="hub">
    <AppHeader eyebrow="校园连接" title="好友" description="找到同学、处理申请，看看本周的兴趣推荐。" />

    <view class="tabs">
      <view
        v-for="item in TABS"
        :key="item.key"
        class="tabs__item"
        :class="{ 'tabs__item--active': tab === item.key }"
        @tap="switchTab(item.key)"
      >
        <text>{{ item.label }}</text>
        <text v-if="item.key === 'requests' && requestTotal" class="tabs__badge">{{ badgeText(requestTotal) }}</text>
      </view>
    </view>

    <StatePanel v-if="loading" variant="loading" description="正在加载好友信息…" />
    <StatePanel
      v-else-if="errorMessage"
      variant="error"
      :description="errorMessage"
      action-text="重新加载"
      @action="reload"
    />

    <!-- 好友列表 -->
    <template v-else-if="tab === 'friends'">
      <view class="search-entry" hover-class="search-entry--active" @tap="openUserSearch">
        <text class="search-entry__icon">🔍</text>
        <text class="search-entry__text">按账号或昵称搜索同学</text>
        <text class="search-entry__arrow">›</text>
      </view>

      <StatePanel
        v-if="friends.length === 0"
        variant="empty"
        title="还没有好友"
        description="搜索同学并发送好友申请，对方通过后会出现在这里"
      />
      <view v-else class="list">
        <view v-for="friend in friends" :key="friend.id" class="row">
          <view class="row__avatar">{{ friend.nickname.slice(0, 1) || '?' }}</view>
          <view class="row__body">
            <text class="row__name">{{ friend.nickname }}</text>
            <text class="row__sub">@{{ friend.account }}</text>
          </view>
          <view class="row__action row__action--muted" @tap="remove(friend)">解除</view>
        </view>
      </view>
    </template>

    <!-- 待处理申请 -->
    <template v-else-if="tab === 'requests'">
      <StatePanel
        v-if="requests.length === 0"
        variant="empty"
        title="没有待处理申请"
        description="有人申请加你为好友时会显示在这里"
      />
      <view v-else class="list">
        <view v-for="request in requests" :key="request.id" class="row">
          <view class="row__avatar">{{ request.requester.nickname.slice(0, 1) || '?' }}</view>
          <view class="row__body">
            <text class="row__name">{{ request.requester.nickname }}</text>
            <text class="row__sub">@{{ request.requester.account }} 想加你为好友</text>
          </view>
          <view v-if="request.status === 'PENDING'" class="row__actions">
            <view class="pill pill--ok" @tap="handle(request, 'ACCEPT')">接受</view>
            <view class="pill pill--no" @tap="handle(request, 'REJECT')">拒绝</view>
          </view>
        </view>
      </view>
    </template>

    <!-- 本周推荐 -->
    <template v-else>
      <view class="tips">
        <text class="tips__text">每周最多推荐 5 人，按共同好友数与近期动态标签相似度排序</text>
        <text class="tips__link" @tap="openInterests">推荐设置 ›</text>
      </view>

      <view v-if="exhausted && recommendations.length === 0" class="exhausted">
        <text class="exhausted__msg">{{ recommendationMessage || '本周推荐已处理完，可在设置中关闭好友推荐' }}</text>
        <text class="exhausted__link" @tap="disableRecommendations">关闭好友推荐</text>
      </view>

      <StatePanel
        v-else-if="recommendations.length === 0"
        variant="empty"
        title="本周暂无推荐"
        description="多发布动态、完善兴趣，会更容易匹配到方向相近的同学"
      />
      <view v-else class="list">
        <view v-for="rec in recommendations" :key="rec.user.id" class="row">
          <Avatar :url="rec.user.avatarUrl" :name="rec.user.nickname" :size="72" />
          <view class="row__body">
            <text class="row__name">{{ rec.user.nickname }}</text>
            <text class="row__sub">{{ rec.reasons.join('；') || '兴趣相近' }}</text>
          </view>
          <view class="row__actions">
            <view class="pill pill--add" @tap="add(rec.user.id)">加好友</view>
            <view class="pill pill--no" @tap="reject(rec.user.id)">不感兴趣</view>
          </view>
        </view>
      </view>
    </template>
  </view>
</template>

<script setup lang="ts">
import AppHeader from '@/components/AppHeader.vue'
/**
 * 好友主页 · 维护人：M05（第三周新增底部 tab）
 *
 * 把好友相关能力集中到一个页面，数据全部来自 M01（已合入 main）：
 *   GET /friends                    好友列表
 *   GET /friend-requests            收到的待处理申请
 *   PUT /friend-requests/{id}       接受 / 拒绝
 *   POST /friend-requests {userId}  发送申请
 *   DELETE /friends/{userId}        解除好友
 *   GET /friends/recommendations    每周推荐（最多 5 人）
 * 搜索用户仍复用 pages/user-search，兴趣与推荐设置复用 pages/interests。
 */
import { ref } from 'vue'
import { onShow } from '@dcloudio/uni-app'
import Avatar from '@/components/Avatar.vue'
import StatePanel from '@/components/StatePanel.vue'
import {
  handleFriendRequest,
  listFriendRequests,
  listFriends,
  removeFriend,
  sendFriendRequest,
} from '@/api/friends.ts'
import type { FriendRequestView, FriendUser } from '@/api/friends.ts'
import {
  getFriendRecommendations,
  getRecommendationSettings,
  rejectRecommendation,
  saveRecommendationSettings,
} from '@/api/interests.ts'
import type { FriendRecommendation } from '@/api/types.ts'
import { describeError } from '@/api/errors.ts'
import { confirmAction, toastError, toastSuccess } from '@/utils/feedback.ts'
import { openRoute, redirectToLogin, requireLogin } from '@/utils/navigate.ts'
import { authStore } from '@/stores/auth.ts'
import { badgeText, pendingFriendRequestCount as requestTotal, setFriendCount, refreshNotificationBadges } from '@/stores/notificationBadge.ts'

type FriendTab = 'friends' | 'requests' | 'recommendations'

const TABS: Array<{ key: FriendTab; label: string }> = [
  { key: 'friends', label: '好友' },
  { key: 'requests', label: '申请' },
  { key: 'recommendations', label: '推荐' },
]

const tab = ref<FriendTab>('friends')
const friends = ref<FriendUser[]>([])
const requests = ref<FriendRequestView[]>([])
const recommendations = ref<FriendRecommendation[]>([])
const exhausted = ref(false)
const recommendationMessage = ref('')
const loading = ref(false)
const errorMessage = ref('')
const acting = ref(false)

async function loadFriends(): Promise<void> {
  const result = await listFriends({ page: 1, pageSize: 50 })
  friends.value = result.items
}

async function loadRequests(): Promise<void> {
  const token = authStore.token
  const result = await listFriendRequests('incoming', { page: 1, pageSize: 50 })
  if (token !== authStore.token) return
  requests.value = result.items
  setFriendCount(result.total)
}

async function loadRecommendations(): Promise<void> {
  const result = await getFriendRecommendations()
  recommendations.value = result.items
  exhausted.value = !!result.exhausted
  recommendationMessage.value = result.message ?? ''
}

async function loadCurrent(): Promise<void> {
  loading.value = true
  errorMessage.value = ''
  try {
    if (tab.value === 'friends') {
      await loadFriends()
    } else if (tab.value === 'requests') {
      await loadRequests()
    } else {
      await loadRecommendations()
    }
  } catch (error) {
    errorMessage.value = describeError(error)
  } finally {
    loading.value = false
  }
}

function reload(): void {
  void loadCurrent()
}

function switchTab(next: FriendTab): void {
  if (tab.value === next) return
  tab.value = next
  void loadCurrent()
}

async function handle(request: FriendRequestView, action: 'ACCEPT' | 'REJECT'): Promise<void> {
  if (acting.value) return
  acting.value = true
  try {
    await handleFriendRequest(request.id, action)
    toastSuccess(action === 'ACCEPT' ? '已添加好友' : '已拒绝申请')
    requests.value = requests.value.filter((item) => item.id !== request.id)
    setFriendCount(Math.max(0, requestTotal.value - 1))
    // 成功成为好友后，服务端下次 GET 会补充一个候选。处理后补齐分页列表。
    if (requestTotal.value > requests.value.length) void loadCurrent()
  } catch (error) {
    toastError(describeError(error))
    void loadCurrent()
  } finally {
    acting.value = false
  }
}

async function add(userId: number): Promise<void> {
  if (acting.value) return
  acting.value = true
  try {
    await sendFriendRequest(userId)
    toastSuccess('好友申请已发送')
    recommendations.value = recommendations.value.filter((item) => item.user.id !== userId)
    await loadRecommendations()
  } catch (error) {
    toastError(describeError(error))
  } finally {
    acting.value = false
  }
}

async function reject(userId: number): Promise<void> {
  if (acting.value) return
  acting.value = true
  try {
    await rejectRecommendation(userId)
    recommendations.value = recommendations.value.filter((item) => item.user.id !== userId)
    await loadRecommendations()
  } catch (error) {
    toastError(describeError(error))
  } finally {
    acting.value = false
  }
}

/** 全部拒绝后只提供关闭入口，用户确认关闭后才修改设置。 */
async function disableRecommendations(): Promise<void> {
  if (acting.value) return
  acting.value = true
  try {
    const settings = await getRecommendationSettings()
    await saveRecommendationSettings({ ...settings, receiveRecommendations: false })
    toastSuccess('已关闭好友推荐')
    await loadRecommendations()
  } catch (error) {
    toastError(describeError(error))
  } finally {
    acting.value = false
  }
}

async function remove(friend: FriendUser): Promise<void> {
  const confirmed = await confirmAction(`解除与「${friend.nickname}」的好友关系？解除后可重新申请。`, '解除好友')
  if (!confirmed) return
  try {
    await removeFriend(friend.id)
    friends.value = friends.value.filter((item) => item.id !== friend.id)
    toastSuccess('已解除好友')
  } catch (error) {
    toastError(describeError(error))
  }
}

function openUserSearch(): void {
  if (requireLogin()) openRoute('userSearch')
}

function openInterests(): void {
  if (requireLogin()) openRoute('interests')
}

onShow(() => {
  if (!authStore.isLoggedIn) {
    redirectToLogin()
    return
  }
  void loadCurrent()
  // 进入页面时顺带取一次待处理申请，用于 tab 上的数字徽标；失败不打断主流程。
  if (tab.value !== 'requests') void refreshNotificationBadges()
})
</script>

<style scoped>
.hub {
  min-height: 100vh;
  padding: 32rpx 32rpx calc(72rpx + env(safe-area-inset-bottom));
  background: var(--page-background);
}

.hub__head {
  display: flex;
  flex-direction: column;
  padding: 4rpx 6rpx 22rpx;
}

.hub__title {
  font-size: 42rpx;
  font-weight: 700;
  color: #15373a;
}

.hub__hint {
  margin-top: 8rpx;
  font-size: 22rpx;
  color: #536e70;
}

.tabs {
  display: flex;
  gap: 12rpx;
  padding: 8rpx;
  border-radius: 999rpx;
  background: #ffffff;
  box-shadow: 0 6rpx 22rpx rgba(27, 71, 71, 0.06);
}

.tabs__item {
  flex: 1;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 8rpx;
  padding: 14rpx 0;
  border-radius: 999rpx;
  font-size: 26rpx;
  color: #536e70;
}

.tabs__item--active {
  background: var(--brand-gradient);
  color: #ffffff;
  font-weight: 600;
}

.tabs__badge {
  min-width: 30rpx;
  padding: 0 8rpx;
  border-radius: 999rpx;
  background: #e5503b;
  color: #ffffff;
  font-size: 18rpx;
  line-height: 30rpx;
  text-align: center;
}

.tabs__item--active .tabs__badge {
  background: #ffffff;
  color: var(--primary);
}

.search-entry {
  display: flex;
  align-items: center;
  gap: 14rpx;
  margin-top: 22rpx;
  padding: 20rpx 26rpx;
  border-radius: 999rpx;
  background: #ffffff;
  border: 1rpx solid #e8efee;
}

.search-entry--active {
  background: #f4f7f7;
}

.search-entry__icon {
  font-size: 26rpx;
}

.search-entry__text {
  flex: 1;
  font-size: 26rpx;
  color: #536e70;
}

.search-entry__arrow {
  font-size: 34rpx;
  color: #c9dedb;
  line-height: 1;
}

.tips {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 18rpx;
  margin-top: 22rpx;
  padding: 18rpx 22rpx;
  border-radius: 16rpx;
  background: var(--primary-soft);
}

.tips__text {
  flex: 1;
  font-size: 22rpx;
  line-height: 1.6;
  color: #536e70;
}

.tips__link {
  flex: 0 0 auto;
  font-size: 22rpx;
  color: var(--primary);
}

.exhausted {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 12rpx;
  margin-top: 20rpx;
  padding: 24rpx;
  border-radius: 18rpx;
  background: #ffffff;
  box-shadow: 0 4rpx 16rpx rgba(27, 71, 71, 0.05);
}

.exhausted__msg {
  font-size: 24rpx;
  line-height: 1.6;
  color: #536e70;
}

.exhausted__link {
  font-size: 24rpx;
  font-weight: 600;
  color: var(--primary);
}

.list {
  display: flex;
  flex-direction: column;
  gap: 16rpx;
  margin-top: 22rpx;
}

.row {
  display: flex;
  align-items: center;
  gap: 18rpx;
  padding: 24rpx;
  border-radius: 20rpx;
  background: #ffffff;
  box-shadow: 0 4rpx 16rpx rgba(27, 71, 71, 0.05);
}

.row__avatar {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 78rpx;
  height: 78rpx;
  border-radius: 50%;
  background: #e5f6ef;
  color: var(--primary);
  font-size: 30rpx;
  font-weight: 600;
}

.row__body {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
}

.row__name {
  font-size: 28rpx;
  font-weight: 600;
  color: #15373a;
}

.row__sub {
  margin-top: 4rpx;
  font-size: 21rpx;
  color: #536e70;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.row__action {
  flex: 0 0 auto;
  font-size: 23rpx;
}

.row__action--muted {
  color: #536e70;
}

.row__actions {
  display: flex;
  gap: 12rpx;
}

.pill {
  padding: 8rpx 22rpx;
  border-radius: 999rpx;
  font-size: 23rpx;
}

.pill--ok {
  color: #ffffff;
  background: var(--brand-gradient);
}

.pill--no {
  color: var(--primary);
  background: #e5f6ef;
}

.pill--add {
  color: #ffffff;
  background: var(--brand-gradient);
}
</style>
