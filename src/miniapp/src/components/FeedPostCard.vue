<template>
  <view class="card" hover-class="card--active" :hover-stay-time="80" @tap="onOpen">
    <!-- 左媒体：首图缩略图 / 视频封面 / 纯文字默认背景 -->
    <view class="card__media">
      <MediaPlaceholder v-if="hasMedia" :media="post.media" variant="card" />
      <view v-else class="card__media-default">
        <text class="card__media-glyph">✎</text>
        <text class="card__media-caption">日常分享</text>
      </view>
    </view>

    <!-- 右信息区 -->
    <view class="card__body">
      <view class="card__head">
        <view class="card__author-wrap" @tap.stop="onAuthor">
          <Avatar :url="post.author?.avatarUrl" :name="authorName" :size="52" />
          <text class="card__author">{{ authorName }}</text>
        </view>
        <text class="card__time">{{ timeText }}</text>
      </view>

      <text class="card__text">{{ excerpt || '分享了一段媒体内容' }}</text>

      <TagRow v-if="post.tags && post.tags.length" :tags="post.tags" />
      <text v-if="businessLabel" class="card__business" :class="businessClass">{{ businessLabel }}</text>

      <view class="card__actions">
        <view class="card-action" :class="{ 'card-action--active': post.liked }" @tap.stop="onLike">
          <text class="card-action__icon">{{ post.liked ? '♥' : '♡' }}</text>
          <text class="card-action__text">{{ likeCount }}</text>
        </view>
        <view class="card-action" @tap.stop="onRate">
          <text class="card-action__icon">★</text>
          <text class="card-action__text">{{ ratingLabel }}</text>
        </view>
        <view class="card-action" @tap.stop="onComment">
          <text class="card-action__icon">💬</text>
          <text class="card-action__text">{{ commentCount }}</text>
        </view>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import type { PostSummary } from '@/api/types.ts'
import Avatar from '@/components/Avatar.vue'
import MediaPlaceholder from '@/components/MediaPlaceholder.vue'
import TagRow from '@/components/TagRow.vue'
import { formatRelativeTime } from '@/utils/format.ts'
import { postExcerpt } from '@/utils/post.ts'

const props = defineProps<{ post: PostSummary }>()

const emit = defineEmits<{
  (event: 'open', id: number): void
  (event: 'author', id: number): void
  (event: 'like', post: PostSummary): void
  (event: 'rate', post: PostSummary): void
  (event: 'comment', post: PostSummary): void
}>()

const authorName = computed(() => props.post.author?.nickname || '匿名用户')
const timeText = computed(() => formatRelativeTime(props.post.createdAt) || '')
const excerpt = computed(() => postExcerpt(props.post.text, 80))
const hasMedia = computed(() => Array.isArray(props.post.media) && props.post.media.length > 0)

const likeCount = computed(() => props.post.likeCount ?? 0)
const commentCount = computed(() => props.post.commentCount ?? 0)

/** 平均分 + 评分人数；无人评分显示“暂无评分”，不显示误导性的 0 分。 */
const ratingLabel = computed(() => {
  const rating = props.post.rating
  if (!rating || rating.average === null || rating.average === undefined || rating.count <= 0) {
    return '暂无评分'
  }
  return `${Number(rating.average).toFixed(1)}分·${rating.count}人`
})

/** 业务状态徽标：求助按已解决/未解决，失物、缺人、预约按 businessStatus。 */
const businessLabel = computed(() => {
  const kind = props.post.kind ?? 'NORMAL'
  if (kind === 'HELP' || kind === 'LOST_FOUND' || kind === 'HELP_WANTED') {
    const prefix = kind === 'HELP' ? '求助' : kind === 'LOST_FOUND' ? '失物' : '缺人'
    if (props.post.statusText) return `${prefix} · ${props.post.statusText}`
  }
  if (kind === 'HELP') return props.post.aidStatus === 'RESOLVED' ? '求助 · 已解决' : '求助'
  if (kind === 'LOST_FOUND') {
    const map: Record<string, string> = { OPEN: '失物 · 寻找中', RESOLVED: '失物 · 已找回', CLOSED: '失物 · 已关闭' }
    return map[props.post.businessStatus ?? ''] ?? '失物'
  }
  if (kind === 'HELP_WANTED') {
    const map: Record<string, string> = {
      OPEN: '缺人 · 招募中',
      FULL: '缺人 · 已满员',
      DEADLINE_PASSED: '缺人 · 已截止',
      CLOSED: '缺人 · 已关闭',
      ENDED: '缺人 · 已结束',
    }
    return map[props.post.businessStatus ?? ''] ?? '缺人'
  }
  return ''
})

const businessClass = computed(() => {
  const label = businessLabel.value
  if (label.includes('已解决') || label.includes('已关闭') || label.includes('已截止') || label.includes('已结束')) {
    return 'card__business--done'
  }
  if (label.includes('已满员')) return 'card__business--warn'
  return 'card__business--open'
})

function onOpen(): void {
  emit('open', props.post.id)
}

function onAuthor(): void {
  emit('author', props.post.author?.id ?? 0)
}

function onLike(): void {
  emit('like', props.post)
}

function onRate(): void {
  emit('rate', props.post)
}

function onComment(): void {
  emit('comment', props.post)
}
</script>

<style scoped>
.card {
  display: flex;
  gap: 20rpx;
  padding: 20rpx;
  background-color: #ffffff;
  border-radius: 22rpx;
  box-shadow: 0 2rpx 12rpx rgba(23, 30, 45, 0.04);
  box-sizing: border-box;
}

.card--active {
  background-color: #fafbfd;
}

.card__media {
  flex: 0 0 210rpx;
  width: 210rpx;
  height: 250rpx;
  border-radius: 16rpx;
  overflow: hidden;
}

.card__media-default {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  width: 100%;
  height: 100%;
  background: linear-gradient(135deg, #ffd9e6, #ffeef4 55%, #e8f1ff);
  color: #e75480;
}

.card__media-glyph {
  font-size: 44rpx;
  line-height: 1.2;
}

.card__media-caption {
  margin-top: 8rpx;
  font-size: 20rpx;
  color: #b86786;
}

.card__body {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
}

.card__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12rpx;
}

.card__author-wrap {
  display: flex;
  align-items: center;
  gap: 10rpx;
  min-width: 0;
}

.card__author {
  font-size: 26rpx;
  font-weight: 600;
  color: #23293a;
  max-width: 220rpx;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.card__time {
  flex-shrink: 0;
  font-size: 20rpx;
  color: #9aa2b1;
}

.card__text {
  display: -webkit-box;
  margin-top: 12rpx;
  font-size: 26rpx;
  line-height: 1.55;
  color: #39404f;
  word-break: break-all;
  overflow: hidden;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 3;
}

.card__business {
  margin-top: 10rpx;
  align-self: flex-start;
  padding: 2rpx 12rpx;
  border-radius: 8rpx;
  font-size: 20rpx;
  line-height: 1.6;
}

.card__business--open {
  color: #0f7a9c;
  background: #e5f5fb;
}

.card__business--warn {
  color: #b26a00;
  background: #fff4e0;
}

.card__business--done {
  color: #7b8496;
  background: #eef0f4;
}

.card__actions {
  display: flex;
  align-items: center;
  gap: 22rpx;
  margin-top: auto;
  padding-top: 12rpx;
}

.card-action {
  display: flex;
  align-items: center;
  gap: 6rpx;
  padding: 6rpx 4rpx;
  font-size: 22rpx;
  color: #7b8496;
}

.card-action--active {
  color: #e75480;
}

.card-action__icon {
  font-size: 24rpx;
}

.card-action__text {
  white-space: nowrap;
}
</style>
