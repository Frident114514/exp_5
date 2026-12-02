<template>
  <view class="comments">
    <view class="comments__head">
      <text class="comments__title">评论</text>
      <text class="comments__count">{{ total }} 条</text>
    </view>

    <view v-if="status === 'loading'" class="comments__loading">
      <text class="comments__loading-text">正在加载评论…</text>
    </view>

    <StatePanel
      v-else-if="status === 'error'"
      variant="error"
      title="评论加载失败"
      :description="errorMessage"
      action-text="重新加载"
      @action="emit('retry')"
    />

    <view v-else-if="!items.length" class="comments__empty">
      <text class="comments__empty-text">还没有评论，来抢沙发</text>
    </view>

    <view v-else class="comments__list">
      <view v-for="item in items" :key="item.id" class="comment">
        <view class="comment__avatar">{{ avatarText(item) }}</view>
        <view class="comment__main">
          <view class="comment__head">
            <text class="comment__author">{{ item.author?.nickname || '匿名用户' }}</text>
            <text class="comment__time">{{ formatDateTime(item.createdAt) }}</text>
          </view>
          <text class="comment__content" selectable>{{ item.content }}</text>
        </view>
      </view>

      <view class="comments__footer">
        <text v-if="loadingMore" class="comments__footer-text">正在加载更多评论…</text>
        <text v-else-if="loadMoreError" class="comments__footer-retry" @tap="emit('loadMore')">
          {{ loadMoreError }}，点击重试
        </text>
        <text v-else-if="!hasMore" class="comments__footer-text">没有更多评论了</text>
        <text v-else class="comments__footer-more" @tap="emit('loadMore')">加载更多评论</text>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import StatePanel from '@/components/StatePanel.vue'
import { formatDateTime } from '@/utils/format.ts'
import type { Comment } from '@/api/types.ts'

withDefaults(
  defineProps<{
    items: Comment[]
    status: 'loading' | 'ready' | 'error'
    total: number
    hasMore: boolean
    loadingMore: boolean
    errorMessage?: string
    loadMoreError?: string
  }>(),
  { errorMessage: '', loadMoreError: '' },
)

const emit = defineEmits<{
  (event: 'loadMore'): void
  (event: 'retry'): void
}>()

function avatarText(item: Comment): string {
  return Array.from(item.author?.nickname || '?')[0] || '?'
}
</script>

<style scoped>
.comments {
  margin-top: 28rpx;
  padding-top: 24rpx;
  border-top: 1rpx solid #f0f2f6;
}

.comments__head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
}

.comments__title {
  font-size: 28rpx;
  font-weight: 600;
  color: #23293a;
}

.comments__count {
  font-size: 22rpx;
  color: #a0a7b6;
}

.comments__loading,
.comments__empty {
  padding: 32rpx 0;
  text-align: center;
}

.comments__loading-text,
.comments__empty-text {
  font-size: 24rpx;
  color: #a0a7b6;
}

.comments__list {
  margin-top: 8rpx;
}

.comment {
  display: flex;
  padding: 20rpx 0;
  border-bottom: 1rpx solid #f4f5f8;
}

.comment__avatar {
  flex-shrink: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  width: 60rpx;
  height: 60rpx;
  border-radius: 50%;
  background-color: #eef2ff;
  color: #3a6ff2;
  font-size: 24rpx;
  font-weight: 600;
}

.comment__main {
  flex: 1;
  margin-left: 16rpx;
  min-width: 0;
}

.comment__head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
}

.comment__author {
  font-size: 24rpx;
  font-weight: 600;
  color: #39404f;
}

.comment__time {
  font-size: 20rpx;
  color: #b6bcc8;
}

.comment__content {
  display: block;
  margin-top: 8rpx;
  font-size: 26rpx;
  line-height: 1.65;
  color: #2b3242;
  word-break: break-all;
}

.comments__footer {
  padding: 20rpx 0 4rpx;
  text-align: center;
}

.comments__footer-text {
  font-size: 22rpx;
  color: #b6bcc8;
}

.comments__footer-more {
  font-size: 24rpx;
  color: #3a6ff2;
}

.comments__footer-retry {
  font-size: 22rpx;
  color: #e5484d;
}
</style>
