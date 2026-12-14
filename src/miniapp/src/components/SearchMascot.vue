<template>
  <view class="mascot" :class="'mascot--' + state">
    <view class="mascot__bubble">
      <text class="mascot__bubble-text">{{ message }}</text>
    </view>

    <view class="mascot__stage">
      <!-- 状态装饰：思考小点 / 开心星星 / 出错汗滴 / 回退问号 -->
      <view v-if="state === 'thinking'" class="mascot__dots">
        <text class="mascot__dot" />
        <text class="mascot__dot" />
        <text class="mascot__dot" />
      </view>
      <text v-if="state === 'happy'" class="mascot__spark">✦</text>
      <text v-if="state === 'error'" class="mascot__sweat">💧</text>
      <text v-if="state === 'fallback'" class="mascot__sign">关键词</text>

      <view class="mascot__body">
        <view class="mascot__crest">
          <view class="mascot__petal mascot__petal--a" />
          <view class="mascot__petal mascot__petal--b" />
          <view class="mascot__petal mascot__petal--c" />
        </view>

        <view class="mascot__face">
          <view class="mascot__eyes">
            <view class="mascot__eye mascot__eye--left" />
            <view class="mascot__eye mascot__eye--right" />
          </view>
          <view class="mascot__mouth" />
          <view class="mascot__cheek mascot__cheek--left" />
          <view class="mascot__cheek mascot__cheek--right" />
        </view>

        <view class="mascot__wing mascot__wing--left" />
        <view class="mascot__wing mascot__wing--right" />
      </view>

      <view class="mascot__feet">
        <view class="mascot__foot" />
        <view class="mascot__foot" />
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
/**
 * 搜索吉祥物 · 维护人：M05
 *
 * 纯 CSS 绘制（不依赖图片素材），状态对应 M03 搜索链路：
 *   idle      未搜索，轻轻浮动
 *   thinking  请求中，模型正在解析（举翅托腮 + 省略号）
 *   happy     有结果，蹦跳 + 星星
 *   empty     零结果，摊手
 *   fallback  模型不可用，已回退关键词检索（举“关键词”小牌）
 *   error     网络/服务异常，冒汗 + 抖动
 *
 * 后续若接入真正的对话式助手（M04 的 /content/generate 合入后），
 * 只需新增状态，不必改页面结构。
 */
type MascotState = 'idle' | 'thinking' | 'happy' | 'empty' | 'fallback' | 'error'

withDefaults(
  defineProps<{
    state?: MascotState
    message?: string
  }>(),
  { state: 'idle', message: '' },
)
</script>

<style scoped>
.mascot {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 12rpx;
  padding: 18rpx 0 8rpx;
}

/* ---------- 气泡 ---------- */
.mascot__bubble {
  max-width: 520rpx;
  padding: 12rpx 24rpx;
  border-radius: 18rpx;
  background: #ffffff;
  border: 1rpx solid #f7e3ea;
  box-shadow: 0 6rpx 18rpx rgba(214, 51, 108, 0.06);
}

.mascot__bubble-text {
  font-size: 22rpx;
  line-height: 1.5;
  color: #7b6a72;
}

/* ---------- 舞台与身体 ---------- */
.mascot__stage {
  position: relative;
  display: flex;
  flex-direction: column;
  align-items: center;
  height: 190rpx;
  justify-content: flex-end;
}

.mascot__body {
  position: relative;
  width: 148rpx;
  height: 134rpx;
  border-radius: 50% 50% 46% 46%;
  background: linear-gradient(180deg, #ffffff, #fff2f7);
  border: 2rpx solid #fbd9e5;
  box-shadow: inset 0 -10rpx 18rpx rgba(214, 51, 108, 0.06), 0 10rpx 24rpx rgba(214, 51, 108, 0.08);
  animation: mascot-float 3.2s ease-in-out infinite;
}

.mascot--thinking .mascot__body {
  animation: mascot-tilt 2.4s ease-in-out infinite;
}

.mascot--happy .mascot__body {
  animation: mascot-bounce 0.7s ease-in-out infinite;
}

.mascot--error .mascot__body {
  animation: mascot-shake 0.45s ease-in-out 3;
}

.mascot--empty .mascot__body {
  animation: mascot-sway 2.6s ease-in-out infinite;
}

/* ---------- 头顶小冠 ---------- */
.mascot__crest {
  position: absolute;
  top: -16rpx;
  left: 50%;
  transform: translateX(-50%);
  width: 60rpx;
  height: 26rpx;
}

.mascot__petal {
  position: absolute;
  width: 22rpx;
  height: 30rpx;
  border-radius: 50% 50% 50% 50%;
  background: #ff9dbf;
  transform-origin: 50% 100%;
}

.mascot__petal--a {
  left: 4rpx;
  transform: rotate(-24deg);
}

.mascot__petal--b {
  left: 19rpx;
  top: -6rpx;
  background: #ffb3cd;
}

.mascot__petal--c {
  right: 4rpx;
  transform: rotate(24deg);
}

/* ---------- 脸（深色屏幕） ---------- */
.mascot__face {
  position: absolute;
  left: 50%;
  top: 22rpx;
  transform: translateX(-50%);
  width: 116rpx;
  height: 88rpx;
  border-radius: 26rpx;
  background: #3b2a33;
  box-shadow: inset 0 2rpx 6rpx rgba(0, 0, 0, 0.25);
}

.mascot__eyes {
  position: absolute;
  top: 26rpx;
  left: 50%;
  transform: translateX(-50%);
  display: flex;
  gap: 22rpx;
}

.mascot__eye {
  width: 16rpx;
  height: 22rpx;
  border-radius: 8rpx;
  background: #fff1f6;
  animation: mascot-blink 4.5s infinite;
}

.mascot__mouth {
  position: absolute;
  left: 50%;
  bottom: 16rpx;
  transform: translateX(-50%);
  width: 26rpx;
  height: 12rpx;
  border-radius: 0 0 999rpx 999rpx;
  border: 3rpx solid #fff1f6;
  border-top: none;
  box-sizing: border-box;
}

.mascot__cheek {
  position: absolute;
  bottom: 20rpx;
  width: 14rpx;
  height: 8rpx;
  border-radius: 50%;
  background: #ff8fb8;
  opacity: 0.7;
}

.mascot__cheek--left {
  left: 12rpx;
}

.mascot__cheek--right {
  right: 12rpx;
}

/* ---------- 不同状态的表情 ---------- */
.mascot--thinking .mascot__eye {
  height: 8rpx;
  border-radius: 4rpx;
  animation: none;
  margin-top: 8rpx;
}

.mascot--thinking .mascot__mouth {
  width: 18rpx;
}

.mascot--happy .mascot__eye {
  height: 8rpx;
  border-radius: 8rpx 8rpx 0 0;
  animation: none;
}

.mascot--happy .mascot__eye--left {
  transform: rotate(-18deg);
}

.mascot--happy .mascot__eye--right {
  transform: rotate(18deg);
}

.mascot--happy .mascot__mouth {
  width: 30rpx;
  height: 18rpx;
  background: #ff8fb8;
  border: none;
  border-radius: 999rpx;
}

.mascot--empty .mascot__eye {
  height: 6rpx;
  border-radius: 4rpx;
  animation: none;
  margin-top: 10rpx;
}

.mascot--empty .mascot__mouth {
  width: 24rpx;
  height: 4rpx;
  border: none;
  border-radius: 4rpx;
  background: #fff1f6;
  bottom: 22rpx;
}

.mascot--fallback .mascot__eye {
  height: 10rpx;
  border-radius: 5rpx;
  animation: none;
  margin-top: 6rpx;
}

.mascot--fallback .mascot__mouth {
  width: 14rpx;
  height: 14rpx;
  border-radius: 50%;
  border: 3rpx solid #fff1f6;
  background: transparent;
}

.mascot--error .mascot__eye {
  width: 18rpx;
  height: 18rpx;
  border-radius: 2rpx;
  background: transparent;
  border: none;
  animation: none;
  position: relative;
}

.mascot--error .mascot__eye::before,
.mascot--error .mascot__eye::after {
  content: '';
  position: absolute;
  left: 0;
  top: 7rpx;
  width: 18rpx;
  height: 4rpx;
  border-radius: 3rpx;
  background: #fff1f6;
}

.mascot--error .mascot__eye::before {
  transform: rotate(45deg);
}

.mascot--error .mascot__eye::after {
  transform: rotate(-45deg);
}

.mascot--error .mascot__mouth {
  width: 22rpx;
  height: 6rpx;
  border: none;
  border-radius: 4rpx;
  background: #fff1f6;
  bottom: 22rpx;
}

/* ---------- 翅膀和脚 ---------- */
.mascot__wing {
  position: absolute;
  top: 56rpx;
  width: 34rpx;
  height: 52rpx;
  border-radius: 50%;
  background: linear-gradient(160deg, #ffd3e2, #ffb3cd);
  border: 2rpx solid #fbc7da;
}

.mascot__wing--left {
  left: -24rpx;
  transform: rotate(18deg);
}

.mascot__wing--right {
  right: -24rpx;
  transform: rotate(-18deg);
}

.mascot--thinking .mascot__wing--left {
  transform: rotate(58deg) translate(6rpx, -12rpx);
}

.mascot--happy .mascot__wing--left {
  transform: rotate(46deg);
}

.mascot--happy .mascot__wing--right {
  transform: rotate(-46deg);
}

.mascot--empty .mascot__wing--left {
  transform: rotate(-16deg) translateY(10rpx);
}

.mascot--empty .mascot__wing--right {
  transform: rotate(16deg) translateY(10rpx);
}

.mascot__feet {
  display: flex;
  gap: 26rpx;
  margin-top: -6rpx;
}

.mascot__foot {
  width: 40rpx;
  height: 18rpx;
  border-radius: 999rpx;
  background: #ffb3cd;
  border: 2rpx solid #fbc7da;
}

/* ---------- 状态装饰 ---------- */
.mascot__dots {
  position: absolute;
  top: 6rpx;
  right: 12rpx;
  display: flex;
  gap: 8rpx;
  padding: 8rpx 16rpx;
  border-radius: 999rpx;
  background: #ffffff;
  border: 1rpx solid #f7e3ea;
}

.mascot__dot {
  width: 10rpx;
  height: 10rpx;
  border-radius: 50%;
  background: #ff8fb8;
  animation: mascot-dot 1.2s infinite;
}

.mascot__dot:nth-child(2) {
  animation-delay: 0.2s;
}

.mascot__dot:nth-child(3) {
  animation-delay: 0.4s;
}

.mascot__spark {
  position: absolute;
  top: 4rpx;
  right: 26rpx;
  font-size: 34rpx;
  color: #ffb020;
  animation: mascot-twinkle 1s ease-in-out infinite;
}

.mascot__sweat {
  position: absolute;
  top: 18rpx;
  right: 20rpx;
  font-size: 26rpx;
  animation: mascot-drop 1.6s ease-in-out infinite;
}

.mascot__sign {
  position: absolute;
  top: 26rpx;
  right: 6rpx;
  padding: 4rpx 12rpx;
  border-radius: 8rpx;
  background: #ffffff;
  border: 2rpx solid #ffb3cd;
  font-size: 18rpx;
  color: #e75480;
  transform: rotate(8deg);
}

/* ---------- 动画 ---------- */
@keyframes mascot-float {
  0%,
  100% {
    transform: translateY(0);
  }
  50% {
    transform: translateY(-8rpx);
  }
}

@keyframes mascot-tilt {
  0%,
  100% {
    transform: rotate(-3deg);
  }
  50% {
    transform: rotate(3deg);
  }
}

@keyframes mascot-bounce {
  0%,
  100% {
    transform: translateY(0);
  }
  50% {
    transform: translateY(-14rpx);
  }
}

@keyframes mascot-sway {
  0%,
  100% {
    transform: rotate(-4deg);
  }
  50% {
    transform: rotate(4deg);
  }
}

@keyframes mascot-shake {
  0%,
  100% {
    transform: translateX(0);
  }
  25% {
    transform: translateX(-6rpx);
  }
  75% {
    transform: translateX(6rpx);
  }
}

@keyframes mascot-blink {
  0%,
  92%,
  100% {
    transform: scaleY(1);
  }
  95% {
    transform: scaleY(0.2);
  }
}

@keyframes mascot-dot {
  0%,
  100% {
    opacity: 0.3;
    transform: translateY(0);
  }
  50% {
    opacity: 1;
    transform: translateY(-6rpx);
  }
}

@keyframes mascot-twinkle {
  0%,
  100% {
    opacity: 0.4;
    transform: scale(0.8);
  }
  50% {
    opacity: 1;
    transform: scale(1.1);
  }
}

@keyframes mascot-drop {
  0%,
  100% {
    transform: translateY(0);
    opacity: 0.6;
  }
  50% {
    transform: translateY(6rpx);
    opacity: 1;
  }
}
</style>
