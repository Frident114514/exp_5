<template>
  <view class="hero">
    <image class="hero__scene" src="/static/campus/szu.jpg" mode="aspectFill" aria-hidden="true" />
    <view class="hero__fade" />
    <view class="hero__topline">
      <view class="hero__mark" />
      <text class="hero__eyebrow">{{ eyebrow }}</text>
    </view>
    <text class="hero__title">{{ title }}</text>
    <text class="hero__description">{{ description }}</text>
  </view>
</template>

<script setup lang="ts">
defineProps<{
  eyebrow: string
  title: string
  description: string
}>()
</script>

<style scoped>
.hero {
  position: relative;
  overflow: hidden;
  margin-bottom: 24rpx;
  padding: 34rpx 32rpx;
  border: 1rpx solid rgba(20, 123, 117, 0.09);
  border-radius: 32rpx;
  color: #15373a;
  background: var(--primary-soft);
  box-shadow: 0 4rpx 16rpx rgba(27, 71, 71, 0.055);
}

.hero__scene, .hero__fade {
  position: absolute;
  top: 0;
  right: 0;
  width: 100%;
  height: 100%;
  pointer-events: none;
}

.hero__fade {
  background: linear-gradient(95deg, #f9fdfc 8%, rgba(242, 251, 250, .96) 40%, rgba(242, 251, 250, .84) 60%, transparent 91%);
}

.hero__topline {
  position: relative;
  display: flex;
  align-items: center;
  gap: 12rpx;
  margin-bottom: 10rpx;
}

.hero__eyebrow {
  color: #147b75;
  font-size: 22rpx;
  font-weight: 700;
  letter-spacing: 3rpx;
}

.hero__mark {
  width: 32rpx;
  height: 8rpx;
  border-radius: 999rpx;
  background: linear-gradient(90deg, #e96b52, #cf4837);
}

.hero__title {
  position: relative;
  z-index: 1;
  display: block;
  margin-bottom: 8rpx;
  font-size: 44rpx;
  font-weight: 800;
  line-height: 1.25;
  letter-spacing: -1rpx;
}

.hero__description {
  position: relative;
  z-index: 1;
  max-width: 66%;
  display: block;
  color: #345657;
  font-size: 25rpx;
  line-height: 1.6;
}
</style>
