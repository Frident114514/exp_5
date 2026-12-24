<template>
  <view class="card" hover-class="card--active" :hover-start-time="0" :hover-stay-time="110" @tap="onOpen">
    <!-- 左媒体：首图缩略图 / 视频封面 / 纯文字默认背景 -->
    <view class="card__media" :class="{ 'card__media--empty': !hasMedia }">
      <MediaPlaceholder v-if="hasMedia" :media="post.media" variant="card" />
      <image v-else class="card__media-default" mode="aspectFill"
        :src="post.id % 2 ? '/static/campus/note-szu.jpg' : '/static/campus/note-search.jpg'" />
    </view>

    <!-- 右信息区 -->
    <view class="card__body">
      <view class="card__head">
        <view class="card__author-wrap" hover-class="card__author-wrap--pressed" hover-stop-propagation @tap.stop="onAuthor">
          <Avatar :url="post.author?.avatarUrl" :name="authorName" :size="46" />
          <text class="card__author">{{ authorName }}</text>
        </view>
        <text class="card__time">{{ timeText }}</text>
      </view>

      <scroll-view v-if="businessLabel || tags.length" class="card__badges" scroll-x :show-scrollbar="false">
        <view class="card__badge-row">
          <text v-if="businessLabel" class="card__business" :class="businessClass">{{ businessLabel }}</text>
          <text v-for="tag in tags" :key="tag" class="card__tag">#{{ tag }}</text>
        </view>
      </scroll-view>

      <text class="card__text">{{ excerpt || '分享了一段媒体内容' }}</text>

      <view class="card__actions">
        <view class="card-action" hover-class="card-action--pressed" hover-stop-propagation :class="{ 'card-action--active': post.liked }" role="button" :aria-label="post.liked ? '取消点赞' : '点赞'" @tap.stop="onLike">
          <image class="card-action__icon" :src="post.liked ? '/static/campus/liked.png' : '/static/campus/heart.png'" />
          <text class="card-action__text">{{ likeCount }}</text>
        </view>
        <view class="card-action" hover-class="card-action--pressed" hover-stop-propagation role="button" aria-label="评分" @tap.stop="onRate">
          <image class="card-action__icon" :src="post.myRating ? '/static/campus/rated.png' : '/static/campus/star.png'" />
          <text class="card-action__text">{{ ratingLabel }}</text>
        </view>
        <view class="card-action" hover-class="card-action--pressed" hover-stop-propagation role="button" aria-label="评论" @tap.stop="onComment">
          <image class="card-action__icon" src="/static/campus/comment.png" />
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
import { formatRelativeTime } from '@/utils/format.ts'
import { postExcerpt, normalizeTags } from '@/utils/post.ts'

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
const tags = computed(() => normalizeTags(props.post.tags))
const hasMedia = computed(() => Array.isArray(props.post.media) && props.post.media.length > 0)

const likeCount = computed(() => props.post.likeCount ?? 0)
const commentCount = computed(() => props.post.commentCount ?? 0)

/** 平均分 + 评分人数；无人评分显示“暂无评分”，不显示误导性的 0 分。 */
const ratingLabel = computed(() => {
  const rating = props.post.rating
  if (!rating || rating.average === null || rating.average === undefined || rating.count <= 0) {
    return '暂无评分'
  }
  return '平均 ' + Number(rating.average).toFixed(1) + '分·' + rating.count + '人'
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
  if (label.includes('已找回') || label.includes('已解决') || label.includes('已关闭') || label.includes('已截止') || label.includes('已结束')) {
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

<style scoped lang="scss">
@import '../styles/campus.scss';
.card { @include panel; display: flex; gap: 13px; padding: 10px 14px 10px 10px; min-width: 0; height: 100%; cursor: pointer; transition: transform .16s, box-shadow .16s, background-color .16s; }
.card--active { transform: scale(.98); background: #edf7f6; box-shadow: inset 0 0 0 1px #c9e2de; transition-duration: .08s; }
.card__media { flex: 0 0 32%; position: relative; align-self: flex-start; overflow: hidden; border-radius: 10px; }
.card__media--empty { align-self: stretch; min-height: 132px; background: $mist; }
.card__media-default { position: absolute; inset: 0; width: 100%; height: 100%; }
.card__body { flex: 1; min-width: 0; display: flex; flex-direction: column; padding: 3px 0 0; }
.card__head, .card__actions { display: flex; align-items: center; justify-content: space-between; gap: 6px; }
.card__author-wrap { display: flex; align-items: center; gap: 6px; min-width: 0; }
.card__author-wrap--pressed { opacity: .72; }
.card__author { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-weight: 650; font-size: 13px; color: $ink; }
.card__time { flex: none; font-size: 11px; color: $muted; }
.card__text { display: -webkit-box; margin: 9px 0 8px; font-size: 15px; line-height: 1.5; color: #203b3d; word-break: break-all; overflow: hidden; -webkit-box-orient: vertical; -webkit-line-clamp: 3; }
.card__badges { width: 100%; margin-top: 8px; white-space: nowrap; }
.card__badge-row { display: flex; align-items: center; gap: 7px; }
.card__business, .card__tag { flex: none; font-size: $small; line-height: 20px; color: $teal; }
.card__business { padding: 0 6px; border-radius: 6px; background: #e5f6ef; }
.card__business--done { color: $muted; background: $mist; }
.card__business--warn { color: #995811; background: #fff2d8; }
.card__actions { margin-top: auto; border-top: 1px solid $edge; margin-bottom: -5px; flex-wrap: wrap; gap: 0 5px; }
.card-action { display: flex; align-items: center; gap: 4px; min-height: 38px; min-width: 36px; color: $muted; font-size: $small; transition: transform .12s; }
.card-action:last-child { justify-content: flex-end; }
.card-action--pressed, .card-action:active { transform: scale(.91); color: $teal; }
.card-action--active { color: $accent; }
.card-action__icon { width: 16px; height: 16px; flex: none; }
.card-action__text { overflow-wrap: anywhere; }
@media (max-width: 359px) { .card { gap: 9px; padding-right: 10px; } .card__media { flex-basis: 29%; } .card-action { font-size: 11px; gap: 3px; } }
@media (min-width: 500px) { .card__media--empty { min-height: 148px; } .card__text { font-size: 16px; } }
@media (hover: hover) and (pointer: fine) {
  .card:hover { box-shadow: 0 8px 22px rgba(27, 71, 71, .12); }
  .card-action:hover { color: $teal; }
}
@media (prefers-reduced-motion: reduce) {
  .card, .card-action { transition: none; }
  .card--active, .card-action--pressed, .card-action:active { transform: none; }
}
</style>
