<template>
  <view class="page">
    <AppHeader eyebrow="校园互动" title="消息通知" description="查看动态互动、招募申请与报名结果" />

    <StatePanel v-if="status === 'loading'" variant="loading" description="正在加载消息…" />
    <StatePanel
      v-else-if="status === 'error'"
      variant="error"
      :description="errorMessage"
      action-text="重新加载"
      @action="load(1)"
    />
    <StatePanel
      v-else-if="items.length === 0"
      variant="empty"
      title="暂时没有新消息"
      description="有人点赞、评论或处理报名后，消息会出现在这里。"
    />
    <view v-else class="list">
      <view class="toolbar">
        <text>{{ notificationUnreadCount ? notificationUnreadCount + ' 条未读' : '已全部阅读' }}</text>
        <button v-if="notificationUnreadCount" class="action" :disabled="marking" @tap="readAll">全部已读</button>
      </view>
      <view
        v-for="item in items"
        :key="item.id"
        class="notice"
        :class="{ 'notice--unread': !item.readAt }"
        @tap="openNotification(item)"
      >
        <view class="notice__icon" :class="{ 'notice__icon--pending': item.type === 'REGISTRATION_SUBMITTED' }">
          {{ iconFor(item.type) }}
          <view v-if="!item.readAt" class="notice__dot" />
        </view>
        <view class="notice__body">
          <view class="notice__head">
            <text class="notice__title">{{ titleFor(item.type) }}</text>
            <text class="notice__time">{{ formatRelativeTime(item.createdAt) }}</text>
          </view>
          <text class="notice__actor">{{ item.actorNickname || '同学' }}</text>
          <text class="notice__text">{{ item.postText == null ? '原动态已不可见' : item.postText || '图片或视频动态' }}</text>
          <text v-if="item.type === 'REGISTRATION_SUBMITTED' && item.appointmentId && item.postText != null" class="notice__hint">管理报名 ›</text>
          <text v-else-if="item.postText != null" class="notice__hint">查看动态 ›</text>
          <text v-else-if="item.registrationId && item.type !== 'REGISTRATION_SUBMITTED'" class="notice__hint">查看我的参与记录 ›</text>
        </view>
      </view>
      <button v-if="hasMore" class="action" :disabled="loading" @tap="load(page + 1)">{{ loading ? '加载中…' : '加载更多' }}</button>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import { onLoad, onPullDownRefresh, onReachBottom } from '@dcloudio/uni-app'
import AppHeader from '@/components/AppHeader.vue'
import StatePanel from '@/components/StatePanel.vue'
import { listNotifications, markNotificationRead, markNotificationsRead } from '@/api/notifications.ts'
import type { NotificationType, NotificationView } from '@/api/types.ts'
import { describeError } from '@/api/errors.ts'
import { formatRelativeTime } from '@/utils/format.ts'
import { toastError } from '@/utils/feedback.ts'
import { authStore } from '@/stores/auth.ts'
import { openRoute, requireLogin } from '@/utils/navigate.ts'
import { notificationUnreadCount, refreshNotificationBadges, setUnreadCount } from '@/stores/notificationBadge.ts'

type LoadStatus = 'loading' | 'ready' | 'error'
const status = ref<LoadStatus>('loading')
const errorMessage = ref('')
const items = ref<NotificationView[]>([])
const page = ref(1)
const hasMore = ref(false)
const loading = ref(false)
const marking = ref(false)

function titleFor(type: NotificationType): string {
  const map: Record<NotificationType, string> = {
    POST_LIKE: '有人赞了你的动态',
    POST_COMMENT: '有人评论了你的动态',
    POST_RATING: '有人给你的动态评分',
    REGISTRATION_SUBMITTED: '收到新的报名申请',
    REGISTRATION_CANCELLED: '发布者取消了你的报名',
    REGISTRATION_APPROVED: '报名已通过',
    REGISTRATION_REJECTED: '报名未通过',
    REGISTRATION_CLOSED: '报名申请已关闭',
  }
  return map[type] || '动态有新消息'
}

function iconFor(type: NotificationType): string {
  if (type === 'POST_LIKE') return '♡'
  if (type === 'POST_COMMENT') return '评'
  if (type === 'POST_RATING') return '☆'
  if (type === 'REGISTRATION_APPROVED') return '✓'
  return '报'
}

async function readAll(): Promise<void> {
  if (marking.value || !requireLogin()) return
  marking.value = true
  const token = authStore.token
  try {
    await markNotificationsRead()
    if (token !== authStore.token) return
    const now = new Date().toISOString()
    for (const item of items.value) item.readAt ??= now
    setUnreadCount(0)
    void refreshNotificationBadges()
  } catch (error) {
    toastError(describeError(error))
  } finally {
    marking.value = false
  }
}

async function openNotification(item: NotificationView): Promise<void> {
  if (marking.value || !requireLogin()) return
  const token = authStore.token
  if (!item.readAt) {
    marking.value = true
    try {
      const updated = await markNotificationRead(item.id)
      if (token !== authStore.token) return
      item.readAt = new Date().toISOString()
      setUnreadCount(Math.max(0, notificationUnreadCount.value - updated))
      void refreshNotificationBadges()
    } catch (error) {
      toastError(describeError(error))
    } finally {
      marking.value = false
    }
  }
  if (token !== authStore.token) return
  if (item.postText == null) {
    if (item.registrationId && item.type !== 'REGISTRATION_SUBMITTED') openRoute('myRegistrations', { tab: 'participating' })
  } else if (item.type === 'REGISTRATION_SUBMITTED' && item.appointmentId) {
    openRoute('myRegistrations', { appointmentId: item.appointmentId })
  } else {
    openRoute('detail', { postId: item.postId })
  }
}

async function load(target: number): Promise<void> {
  if (loading.value || marking.value || !requireLogin()) return
  loading.value = true
  if (target === 1) {
    status.value = 'loading'
    void refreshNotificationBadges()
  }
  errorMessage.value = ''
  try {
    const result = await listNotifications({ page: target, pageSize: 20 })
    const seen = new Set(target === 1 ? [] : items.value.map(item => item.id))
    items.value = target === 1 ? result.items : items.value.concat(result.items.filter(item => !seen.has(item.id)))
    page.value = result.page
    hasMore.value = result.page * result.pageSize < result.total
    status.value = 'ready'
  } catch (error) {
    if (target > 1) return toastError(describeError(error))
    status.value = 'error'
    errorMessage.value = describeError(error)
  } finally {
    loading.value = false
  }
}

onLoad(() => { void load(1) })
onPullDownRefresh(() => { void load(1).finally(() => uni.stopPullDownRefresh()) })
onReachBottom(() => { if (hasMore.value) void load(page.value + 1) })
</script>

<style scoped>
.page {
  min-height: 100vh;
  padding: 32rpx 32rpx calc(72rpx + env(safe-area-inset-bottom));
  background: var(--page-background);
}

.list {
  display: flex;
  flex-direction: column;
  gap: 16rpx;
}

.toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  min-height: 64rpx;
  padding-left: 8rpx;
  font-size: 25rpx;
  color: var(--muted);
}

.action {
  margin: 0;
  padding: 12rpx 16rpx;
  font-size: 25rpx;
  color: var(--primary);
  font-weight: 600;
  background: transparent;
  line-height: 1.6;
}

.notice {
  position: relative;
  display: flex;
  gap: 18rpx;
  padding: 24rpx;
  border: 1rpx solid #e7efed;
  border-radius: 22rpx;
  background: #fff;
  box-shadow: 0 8rpx 24rpx rgba(27, 71, 71, 0.05);
}

.notice--unread {
  border-color: #c8e9dd;
  box-shadow: 0 10rpx 28rpx rgba(40, 147, 113, 0.1);
}

.notice__icon {
  position: relative;
  flex: 0 0 auto;
  width: 64rpx;
  height: 64rpx;
  border-radius: 20rpx;
  display: flex;
  align-items: center;
  justify-content: center;
  background: var(--primary-soft);
  color: var(--primary);
  font-size: 31rpx;
  font-weight: 700;
}

.notice__icon--pending { color: #925605; background: var(--warning-soft); }

.notice__body {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
}

.notice__head {
  display: flex;
  align-items: baseline;
  gap: 12rpx;
}

.notice__title {
  flex: 1;
  font-size: 28rpx;
  font-weight: 700;
  color: #15373a;
}

.notice__time,
.notice__actor,
.notice__hint {
  font-size: 21rpx;
  color: #789091;
}

.notice__actor {
  overflow-wrap: anywhere;
  margin-top: 8rpx;
  color: var(--primary);
}

.notice__text {
  word-break: break-all;
  margin-top: 10rpx;
  overflow: hidden;
  color: #536e70;
  font-size: 24rpx;
  line-height: 1.55;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
}

.notice__hint {
  margin-top: 12rpx;
  color: var(--primary);
}

.notice__dot {
  position: absolute;
  top: -4rpx;
  right: -4rpx;
  width: 19rpx;
  height: 19rpx;
  border: 3rpx solid white;
  border-radius: 50%;
  background: #d85b45;
}
</style>
