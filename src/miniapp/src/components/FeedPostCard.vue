<template>
  <view class="card" hover-class="card--active" :hover-stay-time="80" @tap="onTap">
    <view class="card__head">
      <view class="card__avatar">{{ avatarText }}</view>
      <view class="card__head-main">
        <text class="card__author">{{ authorName }}</text>
        <text class="card__time">{{ timeText }}</text>
      </view>
      <text v-if="kindLabel" class="card__kind" :class="kindClass">{{ kindLabel }}</text>
      <text class="card__rating">{{ ratingText }}</text>
    </view>

    <text v-if="excerpt" class="card__text">{{ excerpt }}</text>
    <text v-else class="card__text card__text--muted">（无正文，仅媒体内容）</text>

    <MediaPlaceholder v-if="hasMedia" :media="post.media" variant="card" />
    <TagRow v-if="post.tags && post.tags.length" :tags="post.tags" />
  </view>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import type { PostSummary } from '@/api/types.ts'
import MediaPlaceholder from '@/components/MediaPlaceholder.vue'
import TagRow from '@/components/TagRow.vue'
import { formatRelativeTime, ratingBadge } from '@/utils/format.ts'
import { postExcerpt } from '@/utils/post.ts'

const props = defineProps<{ post: PostSummary }>()

const emit = defineEmits<{ (event: 'select', id: number): void }>()

const authorName = computed(() => props.post.author?.nickname || '匿名用户')
const avatarText = computed(() => Array.from(authorName.value)[0] || '?')
const timeText = computed(() => formatRelativeTime(props.post.createdAt) || '')
const excerpt = computed(() => postExcerpt(props.post.text, 70))
const ratingText = computed(() => ratingBadge(props.post.rating))
const hasMedia = computed(() => Array.isArray(props.post.media) && props.post.media.length > 0)

/**
 * 业务类型徽标：M02 week3 起列表项带 `kind`；求助在已解决时显示终态。
 * 缺人/失物的报名与缺口状态由详情页的互助聚合接口提供，卡片不重复计算。
 */
const kindLabel = computed(() => {
  const kind = props.post.kind
  if (kind === 'HELP') {
    return props.post.aidStatus === 'RESOLVED' ? '求助 · 已解决' : '求助'
  }
  if (kind === 'HELP_WANTED') return '缺人'
  if (kind === 'LOST_FOUND') return '失物'
  return ''
})

const kindClass = computed(() => {
  if (props.post.kind === 'HELP') {
    return props.post.aidStatus === 'RESOLVED' ? 'card__kind--done' : 'card__kind--help'
  }
  if (props.post.kind === 'HELP_WANTED') return 'card__kind--wanted'
  return 'card__kind--lost'
})

function onTap(): void {
  emit('select', props.post.id)
}
</script>

<style scoped>
.card {
  padding: 28rpx;
  background-color: #ffffff;
  border-radius: 20rpx;
  box-shadow: 0 2rpx 12rpx rgba(23, 30, 45, 0.04);
}

.card--active {
  background-color: #fafbfd;
}

.card__head {
  display: flex;
  align-items: center;
}

.card__avatar {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 76rpx;
  height: 76rpx;
  border-radius: 50%;
  background-color: #ffe9f2;
  color: #e75480;
  font-size: 30rpx;
  font-weight: 600;
}

.card__head-main {
  flex: 1;
  display: flex;
  flex-direction: column;
  margin-left: 18rpx;
  overflow: hidden;
}

.card__author {
  font-size: 28rpx;
  font-weight: 600;
  color: #23293a;
}

.card__time {
  margin-top: 4rpx;
  font-size: 22rpx;
  color: #9aa2b1;
}

.card__rating {
  flex-shrink: 0;
  font-size: 22rpx;
  color: #f5a623;
}

.card__kind {
  flex-shrink: 0;
  margin-right: 12rpx;
  padding: 2rpx 12rpx;
  border-radius: 8rpx;
  font-size: 20rpx;
  line-height: 1.6;
}

.card__kind--help {
  color: #b26a00;
  background: #fff4e0;
}

.card__kind--wanted {
  color: #0f7a9c;
  background: #e5f5fb;
}

.card__kind--lost {
  color: #6a5acd;
  background: #efecff;
}

.card__kind--done {
  color: #7b8496;
  background: #eef0f4;
}

.card__text {
  display: block;
  margin-top: 20rpx;
  font-size: 28rpx;
  line-height: 1.65;
  color: #39404f;
  word-break: break-all;
}

.card__text--muted {
  color: #a0a7b6;
  font-style: italic;
}
</style>
