<template>
  <view class="media" :class="'media--' + variant">
    <!-- 列表：只展示第一张媒体（图片缩略图 / 视频封面），多图在角标显示张数 -->
    <view v-if="variant === 'card'" class="card-media">
      <image
        v-if="first && !failed(first.id)"
        class="card-media__image"
        :src="coverSrc(first)"
        mode="aspectFill"
        @load="checkCover($event, first.id)"
        @error="markFailed(first.id)"
      />
      <view v-else-if="first" class="card-media__fallback">
        <image class="card-media__image" :src="first.id % 2 ? '/static/campus/note-search.jpg' : '/static/campus/note-szu.jpg'" mode="aspectFill" />
        <text class="card-media__fallback-text">暂无预览</text>
      </view>
      <view v-if="first && isVideo(first)" class="card-media__play">
        <text class="card-media__play-icon">▶</text>
      </view>
      <text v-if="total > 1" class="card-media__count">{{ total }}张</text>
    </view>

    <!-- 详情：全部媒体，图片可点开预览，视频直接播放 -->
    <view v-else class="media__grid">
      <view v-for="(item, index) in media" :key="item.id" class="media__tile">
        <video
          v-if="isVideo(item)"
          class="media__video"
          :src="fullSrc(item)"
          :poster="coverSrc(item)"
          controls
          object-fit="cover"
        />
        <image
          v-else-if="!failed(item.id)"
          class="media__image"
          :src="fullSrc(item)"
          mode="aspectFill"
          @tap="preview(index)"
          @error="markFailed(item.id)"
        />
        <view v-else class="media__fallback">
          <text class="media__fallback-text">加载失败</text>
        </view>
        <text v-if="total > 1" class="media__index">{{ index + 1 }}/{{ total }}</text>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import type { MediaItem } from '@/api/types.ts'
import { absoluteMediaUrl } from '@/config/env.ts'
import { isVideoType } from '@/utils/post.ts'

const props = withDefaults(
  defineProps<{
    media: MediaItem[]
    /** card：列表首图/封面；detail：详情全量媒体 */
    variant?: 'card' | 'detail'
  }>(),
  { variant: 'card' },
)

const failedIds = ref<number[]>([])
const media = computed(() => (Array.isArray(props.media) ? props.media : []))
const total = computed(() => media.value.length)
const first = computed(() => media.value[0] ?? null)

function isVideo(item: MediaItem): boolean {
  return isVideoType(item.type)
}

function failed(id: number): boolean {
  return failedIds.value.includes(id)
}

function checkCover(event: Event, id: number): void {
  const size = (event as CustomEvent<{ width: number; height: number }>).detail
  if (size?.width === 1 && size.height === 1) markFailed(id)
}

function markFailed(id: number): void {
  if (!failedIds.value.includes(id)) {
    failedIds.value = [...failedIds.value, id]
  }
}

function toAbsolute(raw: string | null | undefined): string {
  const text = (raw ?? '').trim()
  if (!text) return ''
  return /^https?:\/\//i.test(text) ? text : absoluteMediaUrl(text)
}

/** 列表与详情缩略图：优先 previewUrl（图片缩略图/视频封面），缺省回退原地址。 */
function coverSrc(item: MediaItem): string {
  return toAbsolute(item.previewUrl) || toAbsolute(item.url)
}

/** 详情原图与视频源。 */
function fullSrc(item: MediaItem): string {
  return toAbsolute(item.url) || coverSrc(item)
}

function preview(index: number): void {
  const images = media.value.filter((item) => !isVideo(item) && !failed(item.id))
  const urls = images.map(fullSrc).filter(Boolean)
  if (urls.length === 0) return
  const current = media.value[index]
  const currentUrl = current ? fullSrc(current) : urls[0]
  uni.previewImage({ urls, current: currentUrl })
}
</script>

<style scoped>
.media {
  overflow: hidden;
}

/* 卡片父容器提供高度，缩略图的每一层都要继承，避免百分比高度坍缩。 */
.media--card {
  position: absolute;
  inset: 0;
  width: 100%;
  height: 100%;
}

.card-media {
  position: relative;
  width: 100%;
  height: 100%;
  overflow: hidden;
  background-color: #eef5f4;
}

.card-media__image,
.media__image,
.media__video {
  width: 100%;
  height: 100%;
  display: block;
}

.card-media__fallback,
.media__fallback {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 100%;
  height: 100%;
  background: linear-gradient(135deg, #f1f5f4, #eef5f4);
}

.card-media__fallback-text {
  position: absolute;
  left: 6px;
  bottom: 6px;
  background: rgba(20, 50, 52, .7);
  color: white;
  font-size: 10px;
  line-height: 18px;
  padding: 0 6px;
  border-radius: 6px;
}

.media__fallback-text {
  font-size: 22rpx;
  color: #789091;
}

.card-media__play {
  position: absolute;
  left: 50%;
  top: 50%;
  transform: translate(-50%, -50%);
  width: 72rpx;
  height: 72rpx;
  display: flex;
  align-items: center;
  justify-content: center;
  border-radius: 50%;
  background: rgba(23, 30, 45, 0.55);
}

.card-media__play-icon {
  color: #ffffff;
  font-size: 28rpx;
}

.card-media__count {
  position: absolute;
  right: 8rpx;
  bottom: 8rpx;
  padding: 2rpx 12rpx;
  border-radius: 999rpx;
  background: rgba(23, 30, 45, 0.6);
  color: #ffffff;
  font-size: 20rpx;
  line-height: 1.5;
}

.media__grid {
  display: flex;
  flex-wrap: wrap;
  gap: 8rpx;
}

.media__tile {
  position: relative;
  width: calc(50% - 4rpx);
  height: 300rpx;
  border-radius: 14rpx;
  overflow: hidden;
  background: #eef5f4;
}

.media__tile:only-child {
  width: 100%;
  height: 420rpx;
}

.media__index {
  position: absolute;
  right: 8rpx;
  bottom: 8rpx;
  padding: 0 8rpx;
  border-radius: 8rpx;
  background: rgba(23, 30, 45, 0.55);
  color: #ffffff;
  font-size: 20rpx;
}
</style>
