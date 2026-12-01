<template>
  <view class="media" :class="'media--' + variant">
    <view class="media__grid" :class="gridClass">
      <view v-for="(item, index) in visible" :key="item.id" class="media__tile" @tap="openMedia(item)">
        <image
          v-if="item.type === 'IMAGE'"
          class="media__content"
          :src="mediaUrl(item)"
          mode="aspectFill"
        />
        <video
          v-else-if="statusOf(item) === 'READY'"
          class="media__content"
          :src="mediaUrl(item)"
          :controls="variant === 'detail'"
          object-fit="cover"
        />
        <view v-else class="media__state" :class="`media__state--${statusOf(item).toLowerCase()}`">
          <view v-if="statusOf(item) === 'PROCESSING'" class="media__spinner" />
          <text class="media__state-icon">{{ statusOf(item) === 'FAILED' ? '!' : '…' }}</text>
          <text class="media__state-text">{{ processingText(item) }}</text>
        </view>

        <text v-if="item.type === 'VIDEO'" class="media__kind media__kind--video">视频 · {{ processingText(item) }}</text>
        <text class="media__index">{{ index + 1 }}/{{ total }}</text>
      </view>
      <view v-if="extraCount > 0" class="media__tile media__tile--more">
        <text class="media__more">+{{ extraCount }}</text>
      </view>
    </view>
    <text v-if="variant === 'detail' && hasVideo" class="media__hint">视频为 MP4；处理完成后可直接播放</text>
  </view>
</template>

<script setup lang="ts">
/** 媒体展示与视频处理状态 · M07 页面复用，M06 维护状态口径。 */
import { computed } from 'vue'
import type { MediaItem, MediaProcessingStatus } from '@/api/types.ts'
import { absoluteMediaUrl } from '@/config/env.ts'
import { processingStatusText, resolveProcessingStatus } from '@/utils/media.ts'
import { isVideoType } from '@/utils/post.ts'

const props = withDefaults(
  defineProps<{
    media: MediaItem[]
    /** card：列表缩略图；detail：详情大图与播放 */
    variant?: 'card' | 'detail'
  }>(),
  { variant: 'card' },
)

const limit = computed(() => (props.variant === 'detail' ? 9 : 3))
const total = computed(() => props.media.length)
const hasVideo = computed(() => props.media.some((item) => isVideoType(item.type)))

const visible = computed(() => {
  const hasExtra = total.value > limit.value
  const count = hasExtra ? Math.max(0, limit.value - 1) : Math.min(total.value, limit.value)
  return props.media.slice(0, count)
})

const extraCount = computed(() => Math.max(0, total.value - visible.value.length))
const isSingleVideo = computed(
  () => total.value === 1 && visible.value.length === 1 && isVideoType(visible.value[0].type),
)

const gridClass = computed(() => {
  const count = visible.value.length + (extraCount.value > 0 ? 1 : 0)
  if (isSingleVideo.value) return 'is-video'
  if (count <= 1) return 'is-single'
  if (count === 2) return 'is-double'
  return 'is-triple'
})

function mediaUrl(item: MediaItem): string {
  return absoluteMediaUrl(item.url)
}

function statusOf(item: MediaItem): MediaProcessingStatus {
  return resolveProcessingStatus(item)
}

function processingText(item: MediaItem): string {
  if (item.type !== 'VIDEO') return '图片'
  if (statusOf(item) === 'FAILED' && item.processingMessage) return item.processingMessage
  return processingStatusText(statusOf(item))
}

function openMedia(item: MediaItem): void {
  if (item.type !== 'IMAGE') return
  uni.previewImage({ urls: props.media.filter((media) => media.type === 'IMAGE').map(mediaUrl), current: mediaUrl(item) })
}
</script>

<style scoped>
.media { margin-top: 16rpx; }
.media__grid { display: flex; flex-wrap: wrap; gap: 8rpx; }
.media__tile { position: relative; box-sizing: border-box; display: flex; align-items: center; justify-content: center; overflow: hidden; border: 1rpx solid #e2e6ee; border-radius: 12rpx; background-color: #eef0f4; }
.media__grid.is-single .media__tile, .media__grid.is-video .media__tile { width: 100%; height: 300rpx; }
.media__grid.is-double .media__tile { width: calc(50% - 4rpx); height: 220rpx; }
.media__grid.is-triple .media__tile { width: calc(33.33% - 6rpx); height: 180rpx; }
.media--detail .media__grid.is-single .media__tile, .media--detail .media__grid.is-video .media__tile { height: 420rpx; }
.media--detail .media__grid.is-double .media__tile { height: 260rpx; }
.media--detail .media__grid.is-triple .media__tile { height: 220rpx; }
.media__content { width: 100%; height: 100%; }
.media__state { display: flex; flex-direction: column; align-items: center; justify-content: center; gap: 10rpx; width: 100%; height: 100%; color: #64748b; }
.media__state--failed { color: #c4323d; background: #fff1f2; }
.media__state-icon { font-size: 34rpx; font-weight: 700; }
.media__state-text { padding: 0 12rpx; font-size: 22rpx; text-align: center; }
.media__spinner { width: 42rpx; height: 42rpx; border: 4rpx solid #cbd5e1; border-top-color: #3a6ff2; border-radius: 50%; animation: media-spin 800ms linear infinite; }
.media__kind--video, .media__index { position: absolute; right: 10rpx; bottom: 8rpx; padding: 2rpx 6rpx; border-radius: 5rpx; background: rgba(23, 30, 45, 0.58); color: #fff; font-size: 20rpx; }
.media__kind--video { left: 10rpx; right: auto; }
.media__tile--more { background-color: #e6e9f0; }
.media__more { font-size: 30rpx; color: #59616f; }
.media__hint { display: block; margin-top: 10rpx; font-size: 22rpx; color: #8a93a5; }
@keyframes media-spin { to { transform: rotate(360deg); } }
</style>