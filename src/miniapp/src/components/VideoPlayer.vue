<template>
  <view class="player">
    <video
      :key="renderKey"
      class="player__video"
      :src="currentSrc"
      :poster="poster"
      :title="title"
      :controls="true"
      :show-progress="true"
      :show-fullscreen-btn="true"
      :show-play-btn="true"
      :show-center-play-btn="true"
      :enable-progress-gesture="true"
      :enable-play-gesture="true"
      object-fit="contain"
      @waiting="onWaiting"
      @loadedmetadata="onReady"
      @canplay="onReady"
      @play="onReady"
      @error="onError"
    />
    <view v-if="state === 'loading'" class="player__mask">
      <text class="player__spinner">◌</text>
      <text class="player__mask-text">视频加载中…</text>
    </view>
    <view v-else-if="state === 'error'" class="player__mask player__mask--error">
      <text class="player__error">播放失败，点击重试</text>
      <button class="player__retry" size="mini" @tap="retry">重试</button>
    </view>
    <text v-if="!poster" class="player__poster-hint">未提供封面，播放前显示首帧或黑屏属预期</text>
  </view>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { buildRetrySrc } from '@/utils/media.ts'

const props = withDefaults(
  defineProps<{
    /** 完整视频地址，如 http://127.0.0.1:8080/api/v1/media/33/content */
    src: string
    /** 契约暂未提供封面字段，调用方有值时再传；为空时不伪造。 */
    poster?: string
    title?: string
  }>(),
  { poster: '', title: '动态视频' },
)

type PlayerState = 'loading' | 'ready' | 'error'

const state = ref<PlayerState>('loading')
const attempt = ref(0)
const renderKey = ref(0)

const currentSrc = computed(() => buildRetrySrc(props.src, attempt.value))

watch(
  () => props.src,
  () => {
    attempt.value = 0
    renderKey.value += 1
    state.value = 'loading'
  },
)

function onWaiting(): void {
  if (state.value !== 'error') state.value = 'loading'
}

function onReady(): void {
  state.value = 'ready'
}

function onError(): void {
  state.value = 'error'
}

/** 重建 src 并强制重新挂载 video，绕过缓存与上一次的失败状态。 */
function retry(): void {
  attempt.value += 1
  renderKey.value += 1
  state.value = 'loading'
}

defineExpose({ currentSrc, state, retry })
</script>

<style scoped>
.player {
  position: relative;
  margin-top: 20rpx;
  border-radius: 16rpx;
  overflow: hidden;
  background-color: #10141c;
}

.player__video {
  width: 100%;
  height: 420rpx;
}

.player__mask {
  position: absolute;
  left: 0;
  top: 0;
  right: 0;
  bottom: 0;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  background-color: rgba(16, 20, 28, 0.45);
  pointer-events: none;
}

.player__mask--error {
  background-color: rgba(16, 20, 28, 0.72);
  pointer-events: auto;
}

.player__spinner {
  font-size: 44rpx;
  color: #ffffff;
}

.player__mask-text {
  margin-top: 12rpx;
  font-size: 24rpx;
  color: #ffffff;
}

.player__error {
  font-size: 26rpx;
  color: #ffffff;
}

.player__retry {
  margin-top: 18rpx;
  padding: 0 32rpx;
  height: 60rpx;
  line-height: 60rpx;
  font-size: 24rpx;
  color: #3a6ff2;
  background-color: #ffffff;
  border-radius: 30rpx;
}

.player__retry::after {
  border: none;
}

.player__poster-hint {
  display: block;
  padding: 8rpx 16rpx;
  font-size: 20rpx;
  color: #8a93a5;
  background-color: #f6f7fa;
}
</style>
