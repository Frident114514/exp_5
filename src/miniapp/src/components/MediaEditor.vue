<script setup lang="ts">
/** 作者媒体选择与上传 · 维护人：M06 */
import { computed, nextTick, onBeforeUnmount, ref } from 'vue'
import AppButton from './AppButton.vue'
import { mediaUploader, type MediaUploadTask } from '@/api/media.ts'
import type { MediaType } from '@/api/types.ts'
import { absoluteMediaUrl } from '@/config/env.ts'
import { getErrorMessage } from '@/utils/errors.ts'
import {
  canAddImages,
  canAddVideo,
  createLocalId,
  fileExtension,
  inferMediaType,
  MAX_IMAGES,
  processingStatusText,
  validateSelectedFile,
  type EditableMediaItem,
} from '@/utils/media.ts'

const props = withDefaults(
  defineProps<{
    modelValue: EditableMediaItem[]
    disabled?: boolean
  }>(),
  { disabled: false },
)

const emit = defineEmits<{
  'update:modelValue': [items: EditableMediaItem[]]
}>()

const choosing = ref(false)
const localError = ref('')
const tasks = new Map<string, MediaUploadTask>()

const imageCount = computed(() => props.modelValue.filter((item) => item.type === 'IMAGE').length)
const videoCount = computed(() => props.modelValue.filter((item) => item.type === 'VIDEO').length)
const canImages = computed(() => !props.disabled && canAddImages(props.modelValue))
const canVideo = computed(() => !props.disabled && canAddVideo(props.modelValue))

function replaceItems(items: EditableMediaItem[]): void {
  emit('update:modelValue', items)
}

function patchItem(localId: string, patch: Partial<EditableMediaItem>): void {
  replaceItems(props.modelValue.map((item) => (item.localId === localId ? { ...item, ...patch } : item)))
}

function displayUrl(item: EditableMediaItem): string {
  if (item.source === 'local') return item.filePath
  return absoluteMediaUrl(item.url || item.filePath)
}

function statusText(item: EditableMediaItem): string {
  if (item.uploadStatus === 'uploading') return `上传中 ${item.progress}%`
  if (item.uploadStatus === 'error') return item.error || '上传失败'
  if (item.type === 'VIDEO' && item.processingStatus) return processingStatusText(item.processingStatus)
  return item.source === 'existing' ? '已发布' : '上传完成'
}

async function chooseImages(): Promise<void> {
  if (!canImages.value || choosing.value) return
  localError.value = ''
  const remaining = MAX_IMAGES - imageCount.value
  choosing.value = true
  try {
    const result = await new Promise<UniApp.ChooseImageSuccessCallbackResult>((resolve, reject) => {
      uni.chooseImage({
        count: remaining,
        sizeType: ['original', 'compressed'],
        sourceType: ['album', 'camera'],
        success: resolve,
        fail: reject,
      })
    })
    const rawFiles = result.tempFiles ?? result.tempFilePaths ?? []
    const entries = (Array.isArray(rawFiles) ? rawFiles : [rawFiles]) as unknown[]
    const files = entries.map((entry) => {
      if (typeof entry === 'string') {
        const name = entry.split('/').pop() || `image-${Date.now()}`
        return { path: entry, name, mimeType: '', size: 0 }
      }
      const file = entry as { path?: string; tempFilePath?: string; name?: string; type?: string; size?: number }
      const path = String(file.path || file.tempFilePath || '')
      const name = file.name || path.split('/').pop() || `image-${Date.now()}`
      return { path, name, mimeType: file.type || '', size: Number(file.size || 0) }
    })
    if (!files.length) return
    for (const file of files) {
      const error = validateSelectedFile(file, 'IMAGE')
      if (error) throw new Error(error)
    }
    appendFiles(files, 'IMAGE')
  } catch (error) {
    const message = String((error as { errMsg?: string }).errMsg || '')
    if (!message.toLowerCase().includes('cancel')) localError.value = getErrorMessage(error)
  } finally {
    choosing.value = false
  }
}

async function chooseVideo(): Promise<void> {
  if (!canVideo.value || choosing.value) return
  localError.value = ''
  choosing.value = true
  try {
    const result = await new Promise<{ tempFilePath: string; size?: number }>((resolve, reject) => {
      uni.chooseVideo({
        sourceType: ['album', 'camera'],
        compressed: false,
        success: resolve,
        fail: reject,
      })
    })
    const path = String(result.tempFilePath || '')
    const name = path.split('/').pop() || `video-${Date.now()}.mp4`
    const file = {
      path,
      name,
      mimeType: fileExtension(name) === 'mp4' ? 'video/mp4' : '',
      size: Number(result.size || 0),
    }
    const error = validateSelectedFile(file, 'VIDEO')
    if (error) throw new Error(error)
    appendFiles([file], 'VIDEO')
  } catch (error) {
    const message = String((error as { errMsg?: string }).errMsg || '')
    if (!message.toLowerCase().includes('cancel')) localError.value = getErrorMessage(error)
  } finally {
    choosing.value = false
  }
}

function appendFiles(files: Array<{ path: string; name: string; mimeType: string; size: number }>, type: MediaType): void {
  const items: EditableMediaItem[] = files.map((file) => ({
    localId: createLocalId(),
    source: 'local',
    type,
    filePath: file.path,
    name: file.name,
    mimeType: file.mimeType || (type === 'VIDEO' ? 'video/mp4' : ''),
    size: file.size,
    uploadStatus: 'uploading',
    progress: 0,
  }))
  replaceItems([...props.modelValue, ...items])
  void nextTick(() => {
    for (const item of items) void uploadOne(item)
  })
}

async function uploadOne(item: EditableMediaItem): Promise<void> {
  patchItem(item.localId, { uploadStatus: 'uploading', progress: 0, error: '' })
  try {
    const result = await mediaUploader.upload({
      filePath: item.filePath,
      type: item.type,
      onProgress: (progress) => {
        if (props.modelValue.some((current) => current.localId === item.localId)) {
          patchItem(item.localId, { progress })
        }
      },
      onTask: (task) => tasks.set(item.localId, task),
    })
    tasks.delete(item.localId)
    patchItem(item.localId, {
      uploadStatus: 'success',
      progress: 100,
      mediaId: result.mediaId,
      url: result.url,
      mimeType: result.mimeType || item.mimeType,
      size: result.size || item.size,
      processingStatus: result.processingStatus ?? (item.type === 'VIDEO' ? 'PROCESSING' : 'READY'),
      processingMessage: result.processingMessage,
      error: '',
    })
  } catch (error) {
    tasks.delete(item.localId)
    if (!props.modelValue.some((current) => current.localId === item.localId)) return
    patchItem(item.localId, {
      uploadStatus: 'error',
      error: getErrorMessage(error),
    })
  }
}

function retry(item: EditableMediaItem): void {
  if (props.disabled) return
  void uploadOne(item)
}

function remove(item: EditableMediaItem): void {
  if (props.disabled && item.source === 'existing') {
    localError.value = '当前正在提交，暂不能移除媒体'
    return
  }
  tasks.get(item.localId)?.abort?.()
  tasks.delete(item.localId)
  replaceItems(props.modelValue.filter((current) => current.localId !== item.localId))
}

onBeforeUnmount(() => {
  for (const task of tasks.values()) task.abort?.()
  tasks.clear()
})
</script>

<template>
  <view class="media-editor">
    <view class="media-editor__heading">
      <view>
        <text class="section__title">图片或视频</text>
        <text class="section__desc">1–9 张图片，或 1 个 MP4 视频；图片与视频不能混合。</text>
      </view>
      <text class="media-editor__count">{{ imageCount }}/{{ MAX_IMAGES }} 图片 · {{ videoCount }}/1 视频</text>
    </view>

    <view class="media-editor__actions">
      <AppButton type="secondary" :block="false" :disabled="!canImages" :loading="choosing" @click="chooseImages">
        添加图片
      </AppButton>
      <AppButton type="ghost" :block="false" :disabled="!canVideo" :loading="choosing" @click="chooseVideo">
        添加视频
      </AppButton>
    </view>

    <text v-if="localError" class="form-error media-editor__error">{{ localError }}</text>

    <view v-if="modelValue.length" class="media-grid">
      <view v-for="item in modelValue" :key="item.localId" class="media-card">
        <image v-if="item.type === 'IMAGE'" class="media-card__preview" :src="displayUrl(item)" mode="aspectFill" />
        <view v-else class="media-card__preview media-card__preview--video">
          <video
            v-if="(item.processingStatus ?? 'READY') === 'READY'"
            class="media-card__video"
            :src="displayUrl(item)"
            object-fit="cover"
            :controls="false"
          />
          <text v-else class="media-card__placeholder">视频</text>
          <text class="media-card__video-label">MP4</text>
        </view>

        <view class="media-card__status">
          <text>{{ statusText(item) }}</text>
          <view v-if="item.uploadStatus === 'uploading'" class="media-card__progress">
            <view class="media-card__progress-fill" :style="{ width: `${item.progress}%` }" />
          </view>
        </view>

        <view class="media-card__actions">
          <button v-if="item.uploadStatus === 'error'" class="media-card__action" @tap="retry(item)">重试</button>
          <button class="media-card__action media-card__action--danger" @tap="remove(item)">移除</button>
        </view>
      </view>
    </view>
  </view>
</template>

<style lang="scss" scoped>
.media-editor {
  display: flex;
  flex-direction: column;
  gap: $space-sm;

  &__heading {
    @include flex-between;

    align-items: flex-start;
    gap: $space-sm;
  }

  &__count {
    flex: 0 0 auto;
    font-size: $font-size-caption;
    color: $text-tertiary;
  }

  &__actions {
    display: flex;
    flex-wrap: wrap;
    gap: $space-sm;
  }

  &__error {
    margin-top: 0;
  }
}

.media-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: $space-sm;
}

.media-card {
  position: relative;
  overflow: hidden;
  border: 1px solid $border-color;
  border-radius: $radius-md;
  background: $bg-muted;

  &__preview {
    display: block;
    width: 100%;
    height: 210rpx;
  }

  &__preview--video {
    position: relative;
    @include flex-center;
  }

  &__video {
    width: 100%;
    height: 100%;
  }

  &__placeholder {
    color: $text-tertiary;
    font-size: $font-size-body;
  }

  &__video-label {
    position: absolute;
    left: $space-xs;
    bottom: $space-xs;
    padding: 2rpx 8rpx;
    color: #fff;
    border-radius: $radius-sm;
    background: rgba(23, 30, 45, 0.62);
    font-size: 20rpx;
  }

  &__status {
    display: flex;
    flex-direction: column;
    gap: 6rpx;
    padding: $space-xs;
    font-size: $font-size-caption;
    color: $text-secondary;
    background: $bg-card;
  }

  &__progress {
    height: 6rpx;
    overflow: hidden;
    border-radius: 999rpx;
    background: $brand-primary-light;
  }

  &__progress-fill {
    height: 100%;
    border-radius: inherit;
    background: $brand-primary;
    transition: width 160ms ease;
  }

  &__actions {
    display: flex;
    border-top: 1px solid $divider-color;
    background: $bg-card;
  }

  &__action {
    @include button-reset;

    flex: 1;
    height: 68rpx;
    color: $brand-primary;
    font-size: $font-size-caption;

    &--danger {
      color: $color-danger;
    }
  }
}

@media (max-width: 420px) {
  .media-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
</style>