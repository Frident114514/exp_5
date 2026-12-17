<template>
  <view v-if="visible" class="cropper">
    <view class="cropper__backdrop" @tap="cancel" @touchmove.stop.prevent />
    <view class="cropper__panel" @tap.stop>
      <view class="cropper__head">
        <text class="cropper__title">裁剪头像</text>
        <text class="cropper__hint">拖动图片移动，滑动下方缩放，白色圆圈内为正方形裁剪区</text>
      </view>

      <view class="cropper__stage">
        <movable-area class="cropper__area" :style="areaStyle">
          <movable-view
            v-if="ready"
            class="cropper__view"
            direction="all"
            :x="offsetX"
            :y="offsetY"
            :style="viewStyle"
            :scale="false"
            :inertia="false"
            @change="onMove"
          >
            <image class="cropper__image" :src="src" mode="scaleToFill" />
          </movable-view>
          <view class="cropper__ring" :style="areaStyle" />
        </movable-area>
        <text v-if="!ready && !error" class="cropper__loading">正在读取图片…</text>
      </view>

      <view class="cropper__zoom">
        <text class="cropper__zoom-label">缩放 {{ Math.round(zoom * 100) }}%</text>
        <slider
          class="cropper__slider"
          :min="1"
          :max="3"
          :step="0.05"
          :value="zoom"
          active-color="#ff6b9d"
          background-color="#f0f2f6"
          block-size="24"
          @changing="onZoom"
          @change="onZoom"
        />
      </view>

      <text v-if="error" class="cropper__error">{{ error }}</text>

      <view class="cropper__actions">
        <view class="cropper-btn cropper-btn--ghost" @tap="reselect">重新选择</view>
        <view class="cropper-btn cropper-btn--ghost" @tap="cancel">取消</view>
        <view
          class="cropper-btn cropper-btn--primary"
          :class="{ 'cropper-btn--disabled': !ready || exporting }"
          @tap="confirm"
        >
          {{ exporting ? '处理中…' : '确定' }}
        </view>
      </view>

      <!-- 离屏画布：绘制裁剪区域后导出临时 JPEG -->
      <canvas
        class="cropper__canvas"
        canvas-id="avatar-crop-canvas"
        id="avatar-crop-canvas"
        :style="canvasStyle"
      />
    </view>
  </view>
</template>

<script setup lang="ts">
import { computed, getCurrentInstance, ref, watch } from 'vue'

/** 裁剪区域在 750 设计稿下的边长（rpx）。 */
const AREA_RPX = 520
const OUTPUT = 512

const props = defineProps<{
  visible: boolean
  /** chooseImage / chooseMedia 返回的临时文件路径。 */
  src: string
}>()

const emit = defineEmits<{
  (e: 'update:visible', value: boolean): void
  (e: 'cropped', filePath: string): void
  (e: 'reselect'): void
}>()

const instance = getCurrentInstance()

const areaPx = computed(() => {
  try {
    return uni.upx2px(AREA_RPX)
  } catch {
    return AREA_RPX / 2
  }
})
const areaStyle = computed(() => ({ width: `${areaPx.value}px`, height: `${areaPx.value}px` }))
const canvasStyle = computed(() => ({ width: `${OUTPUT}px`, height: `${OUTPUT}px` }))

const natural = ref({ width: 0, height: 0 })
const zoom = ref(1)
const offsetX = ref(0)
const offsetY = ref(0)
const ready = ref(false)
const error = ref('')
const exporting = ref(false)

const baseScale = computed(() => {
  const { width, height } = natural.value
  if (!width || !height) return 1
  return Math.max(areaPx.value / width, areaPx.value / height)
})

const displayW = computed(() => natural.value.width * baseScale.value * zoom.value)
const displayH = computed(() => natural.value.height * baseScale.value * zoom.value)
const viewStyle = computed(() => ({ width: `${displayW.value}px`, height: `${displayH.value}px` }))

function clamp(value: number, min: number, max: number): number {
  return Math.min(max, Math.max(min, value))
}

function clampOffset(): void {
  offsetX.value = clamp(offsetX.value, areaPx.value - displayW.value, 0)
  offsetY.value = clamp(offsetY.value, areaPx.value - displayH.value, 0)
}

function resetView(): void {
  zoom.value = 1
  offsetX.value = (areaPx.value - displayW.value) / 2
  offsetY.value = (areaPx.value - displayH.value) / 2
  clampOffset()
  ready.value = true
}

async function readImage(): Promise<void> {
  ready.value = false
  error.value = ''
  if (!props.src) {
    error.value = '未选择图片'
    return
  }
  try {
    const info = await new Promise<{ width: number; height: number }>((resolve, reject) => {
      uni.getImageInfo({
        src: props.src,
        success: (res) => resolve({ width: res.width, height: res.height }),
        fail: () => reject(new Error('read failed')),
      })
    })
    if (!info.width || !info.height) {
      error.value = '图片读取失败，请换一张 JPG、PNG 或 WebP 图片（HEIC 等格式可能无法读取）'
      return
    }
    natural.value = info
    resetView()
  } catch {
    error.value = '图片读取失败，请换一张 JPG、PNG 或 WebP 图片（HEIC 等格式可能无法读取）'
  }
}

watch(
  () => [props.visible, props.src] as const,
  ([visible]) => {
    if (!visible) return
    void readImage()
  },
  { immediate: true },
)

function onMove(event: { detail?: { x?: number; y?: number } }): void {
  const x = Number(event.detail?.x)
  const y = Number(event.detail?.y)
  if (Number.isFinite(x)) offsetX.value = x
  if (Number.isFinite(y)) offsetY.value = y
}

function onZoom(event: { detail?: { value?: number } }): void {
  const next = Number(event.detail?.value)
  if (!Number.isFinite(next) || !props.visible) return
  const target = clamp(next, 1, 3)
  const previous = zoom.value
  if (Math.abs(target - previous) < 0.0001) return
  const center = areaPx.value / 2
  const ratio = target / previous
  // 以裁剪框中心为锚点缩放，保持当前视野不跳动
  let nx = center - (center - offsetX.value) * ratio
  let ny = center - (center - offsetY.value) * ratio
  zoom.value = target
  const maxX = 0
  const maxY = 0
  nx = clamp(nx, areaPx.value - displayW.value, maxX)
  ny = clamp(ny, areaPx.value - displayH.value, maxY)
  offsetX.value = nx
  offsetY.value = ny
}

function cancel(): void {
  if (exporting.value) return
  emit('update:visible', false)
}

function reselect(): void {
  if (exporting.value) return
  emit('reselect')
}

function drawCrop(sx: number, sy: number, sw: number, sh: number): Promise<string> {
  return new Promise<string>((resolve, reject) => {
    const ctx = uni.createCanvasContext('avatar-crop-canvas', instance?.proxy)
    ctx.setFillStyle('#ffffff')
    ctx.fillRect(0, 0, OUTPUT, OUTPUT)
    ctx.drawImage(props.src, sx, sy, sw, sh, 0, 0, OUTPUT, OUTPUT)
    ctx.draw(false, () => {
      uni.canvasToTempFilePath(
        {
          canvasId: 'avatar-crop-canvas',
          x: 0,
          y: 0,
          width: OUTPUT,
          height: OUTPUT,
          destWidth: OUTPUT,
          destHeight: OUTPUT,
          fileType: 'jpg',
          quality: 0.92,
          success: (res) => resolve(res.tempFilePath),
          fail: () => reject(new Error('export failed')),
        },
        instance?.proxy,
      )
    })
  })
}

async function confirm(): Promise<void> {
  if (!ready.value || exporting.value) return
  exporting.value = true
  error.value = ''
  try {
    const scale = baseScale.value * zoom.value
    const size = areaPx.value / scale
    const maxSx = Math.max(0, natural.value.width - size)
    const maxSy = Math.max(0, natural.value.height - size)
    const sx = clamp(-offsetX.value / scale, 0, maxSx)
    const sy = clamp(-offsetY.value / scale, 0, maxSy)
    const path = await drawCrop(sx, sy, size, size)
    emit('cropped', path)
  } catch {
    error.value = '裁剪失败，请重试或换一张图片'
  } finally {
    exporting.value = false
  }
}
</script>

<style scoped>
.cropper {
  position: fixed;
  inset: 0;
  z-index: 1200;
  display: flex;
  align-items: center;
  justify-content: center;
}

.cropper__backdrop {
  position: absolute;
  inset: 0;
  background: rgba(15, 19, 28, 0.62);
}

.cropper__panel {
  position: relative;
  z-index: 1;
  box-sizing: border-box;
  width: 640rpx;
  padding: 28rpx;
  border-radius: 28rpx;
  background: #ffffff;
  box-shadow: 0 16rpx 48rpx rgba(15, 19, 28, 0.28);
}

.cropper__head {
  display: flex;
  flex-direction: column;
  gap: 6rpx;
}

.cropper__title {
  font-size: 30rpx;
  font-weight: 700;
  color: #1d2129;
}

.cropper__hint {
  font-size: 21rpx;
  color: #86909c;
}

.cropper__stage {
  position: relative;
  display: flex;
  align-items: center;
  justify-content: center;
  margin-top: 20rpx;
  overflow: hidden;
  border-radius: 16rpx;
  background: #1a1d24;
}

.cropper__area {
  display: block;
  overflow: hidden;
  background: #1a1d24;
}

.cropper__view {
  display: block;
}

.cropper__image {
  width: 100%;
  height: 100%;
  display: block;
}

.cropper__ring {
  position: absolute;
  left: 0;
  top: 0;
  box-sizing: border-box;
  border-radius: 50%;
  border: 3rpx solid rgba(255, 255, 255, 0.95);
  /* 圆形遮罩：圆外区域压暗 */
  box-shadow: 0 0 0 2000rpx rgba(15, 19, 28, 0.55);
  pointer-events: none;
}

.cropper__loading {
  position: absolute;
  font-size: 24rpx;
  color: #ffffff;
}

.cropper__zoom {
  display: flex;
  align-items: center;
  gap: 16rpx;
  margin-top: 18rpx;
}

.cropper__zoom-label {
  flex: 0 0 auto;
  font-size: 22rpx;
  color: #4e5969;
}

.cropper__slider {
  flex: 1;
}

.cropper__error {
  display: block;
  margin-top: 10rpx;
  font-size: 23rpx;
  color: #e5484d;
}

.cropper__actions {
  display: flex;
  gap: 14rpx;
  margin-top: 20rpx;
}

.cropper-btn {
  flex: 1;
  display: flex;
  align-items: center;
  justify-content: center;
  height: 76rpx;
  border-radius: 14rpx;
  font-size: 25rpx;
  font-weight: 600;
}

.cropper-btn--ghost {
  background: #f4f6fa;
  color: #4e5969;
}

.cropper-btn--primary {
  background: linear-gradient(135deg, #ff8fb8, #ff5c93);
  color: #ffffff;
}

.cropper-btn--disabled {
  opacity: 0.55;
}

.cropper__canvas {
  position: fixed;
  left: -9999px;
  top: -9999px;
  opacity: 0;
  pointer-events: none;
}
</style>
