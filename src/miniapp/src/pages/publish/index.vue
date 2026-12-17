<template>
  <view class="page-shell">
    <view class="page-content">
      <view class="card">
        <view class="section-heading">
          <view>
            <text class="section-heading__title">发布动态</text>
            <text class="section-heading__hint">记录校园生活，图片、视频与文字都可以分享</text>
          </view>
          <text :class="['counter', { 'counter--danger': textLength > POST_TEXT_MAX_LENGTH }]">
            {{ textLength }} / {{ POST_TEXT_MAX_LENGTH }}
          </text>
        </view>

        <textarea
          v-model="text"
          class="post-input"
          :disabled="submitting"
          :maxlength="-1"
          placeholder="分享今天发生的事情……"
          placeholder-class="post-input__placeholder"
          @input="onTextInput"
        />

        <!-- 媒体：图片最多 9 张，视频 1 个 -->
        <view class="media-section">
          <view class="media-head">
            <text class="section-label">图片 / 视频</text>
            <text class="media-hint">图片最多 9 张（单张 ≤10MB），视频 1 个（≤50MB）</text>
          </view>
          <view v-if="mediaItems.length" class="media-grid">
            <view v-for="item in mediaItems" :key="item.localId" class="media-item">
              <image
                v-if="item.kind === 'image'"
                class="media-item__content"
                :src="item.previewPath"
                mode="aspectFill"
              />
              <video v-else class="media-item__content" :src="item.previewPath" controls />
              <view class="media-item__remove" @tap.stop="removeMedia(item)">
                <text>×</text>
              </view>
              <view v-if="item.kind === 'video'" class="media-item__badge">视频</view>
              <view v-if="item.status === 'uploading'" class="media-item__mask">
                <text class="media-item__mask-text">{{ item.progress }}%</text>
              </view>
              <view v-else-if="item.status === 'failed'" class="media-item__mask media-item__mask--failed" @tap.stop="retryMedia(item)">
                <text class="media-item__mask-text">上传失败，点击重试</text>
              </view>
            </view>
          </view>
          <view v-if="canAddMedia" class="media-add" @tap="chooseMedia">
            <text class="media-add__icon">＋</text>
            <text class="media-add__text">{{ mediaItems.length ? '继续添加' : '添加图片或视频' }}</text>
          </view>
        </view>

        <!-- 标签：最多 5 个，每个 1–20 字 -->
        <view class="tag-section">
          <view class="tag-head">
            <text class="section-label">标签</text>
            <text class="tag-count">{{ tags.length }}/5</text>
          </view>
          <view v-if="tags.length" class="tag-list">
            <view v-for="tag in tags" :key="tag" class="tag-chip">
              <text>#{{ tag }}</text>
              <text class="tag-chip__remove" @tap.stop="removeTag(tag)">×</text>
            </view>
          </view>
          <view class="tag-input-row">
            <input
              v-model="tagDraft"
              class="tag-input"
              maxlength="20"
              placeholder="输入标签后添加（最长 20 字）"
              :disabled="submitting"
              @confirm="addTagDraft"
            />
            <view class="tag-add-btn" @tap="addTagDraft">添加</view>
          </view>
          <text v-if="tagError" class="field-error">{{ tagError }}</text>
          <view class="tag-preset-row">
            <text class="tag-preset-label">推荐：</text>
            <view
              v-for="tag in presetTags"
              :key="tag"
              class="tag-preset"
              :class="{ 'tag-preset--disabled': tags.length >= 5 }"
              @tap="addTag(tag)"
            >
              #{{ tag }}
            </view>
          </view>
        </view>

        <!-- 文案与标签建议：只读建议，用户确认后采用 -->
        <view class="suggest-section">
          <view class="suggest-head">
            <text class="section-label">文案与标签建议</text>
            <view
              class="suggest-btn"
              :class="{ 'suggest-btn--disabled': suggestLoading || !text.trim() }"
              @tap="requestSuggestions"
            >
              {{ suggestLoading ? '生成中…' : '获取建议' }}
            </view>
          </view>
          <text class="suggest-hint">建议仅供参考，需你点“采用”后才会修改草稿，不会自动替换</text>
          <text v-if="suggestError" class="field-error">{{ suggestError }}</text>
          <view v-if="suggestion" class="suggest-panel">
            <view v-if="suggestion.suggestedText" class="suggest-block">
              <text class="suggest-block__label">文案建议</text>
              <text class="suggest-block__content">{{ suggestion.suggestedText }}</text>
              <view class="suggest-block__actions">
                <text class="mini-link" @tap="adoptText">采用</text>
                <text class="mini-link mini-link--muted" @tap="dismissSuggestion">不用</text>
              </view>
            </view>
            <view v-if="suggestion.suggestedTags && suggestion.suggestedTags.length" class="suggest-block">
              <text class="suggest-block__label">标签建议</text>
              <view class="suggest-tags">
                <view
                  v-for="tag in suggestion.suggestedTags"
                  :key="tag"
                  class="tag-preset tag-preset--suggest"
                  @tap="adoptTag(tag)"
                >
                  #{{ tag }}
                </view>
              </view>
            </view>
            <text
              v-if="!suggestion.suggestedText && (!suggestion.suggestedTags || suggestion.suggestedTags.length === 0)"
              class="suggest-empty"
            >
              暂时没有可用的建议，可以继续手动编辑
            </text>
          </view>
        </view>

        <StatusPanel
          v-if="status === 'success'"
          class="feedback"
          tone="success"
          title="发布成功"
          message="动态已发布，可以在“我的动态”里查看。"
        />

        <StatusPanel
          v-if="status === 'error'"
          class="feedback"
          tone="error"
          title="发布失败"
          :message="apiErrorMessage"
        />

        <text v-if="submitHint" class="field-error">{{ submitHint }}</text>

        <button
          v-if="status !== 'success'"
          class="primary-button"
          :disabled="submitting"
          @tap="submit"
        >
          {{ submitting ? '正在发布…' : status === 'error' ? '重新发布' : '发布动态' }}
        </button>

        <view v-if="status === 'success'" class="success-actions">
          <button class="primary-button" @tap="openMyPosts">查看我的动态</button>
          <button class="secondary-button" @tap="continuePublishing">继续发布</button>
        </view>
      </view>

      <button class="text-button" @tap="openMyPosts">返回我的动态</button>
    </view>
  </view>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import { onShow } from '@dcloudio/uni-app'
import StatusPanel from '@/components/StatusPanel.vue'
import { getPostApi } from '@/api/runtime'
import { uploadMedia } from '@/api/media'
import { suggestPostText } from '@/api/search'
import { describeError } from '@/api/errors'
import { authStore } from '@/stores/auth'
import { redirectToLogin } from '@/utils/navigate'
import { countCodePoints, POST_TEXT_MAX_LENGTH, validateEditedText } from '@/utils/postRules'
import { toastError } from '@/utils/feedback'
import type { PostSuggestionResult } from '@/api/types'

// 发布是底部 tab 页：未登录先引导登录，登录后回到本页。
onShow(() => {
  if (!authStore.isLoggedIn) {
    redirectToLogin()
  }
})

type RequestStatus = 'idle' | 'submitting' | 'success' | 'error'
type MediaKind = 'image' | 'video'
type UploadStatus = 'uploading' | 'done' | 'failed'

interface MediaDraft {
  localId: string
  tempPath: string
  previewPath: string
  kind: MediaKind
  size: number
  status: UploadStatus
  progress: number
  mediaId?: number
  url?: string
  error?: string
}

interface ChosenMedia {
  path: string
  kind: MediaKind
  size: number
}

const IMAGE_EXTS = ['jpg', 'jpeg', 'png', 'webp']
const VIDEO_EXTS = ['mp4']
const MAX_IMAGES = 9
const MAX_IMAGE_BYTES = 10 * 1024 * 1024
const MAX_VIDEO_BYTES = 50 * 1024 * 1024
const MAX_VIDEO_COUNT = 1
const MAX_TAGS = 5
const PRESET_TAGS = ['校园', '美食', '学习', '运动', '生活']

const text = ref('')
const tags = ref<string[]>([])
const tagDraft = ref('')
const tagError = ref('')
const mediaItems = ref<MediaDraft[]>([])
const presetTags = PRESET_TAGS

const status = ref<RequestStatus>('idle')
const submitting = ref(false)
const createdPostId = ref<number | null>(null)
const apiErrorMessage = ref('')
const submitHint = ref('')

const suggestion = ref<PostSuggestionResult | null>(null)
const suggestLoading = ref(false)
const suggestError = ref('')

let sequence = 0
const pendingQueue: string[] = []
let queueRunning = false

const textLength = computed(() => countCodePoints(text.value))
const canAddMedia = computed(
  () => !mediaItems.value.some((item) => item.kind === 'video') && mediaItems.value.length < MAX_IMAGES,
)

function extOf(path: string): string {
  const match = /\.([A-Za-z0-9]+)(?:\?.*)?$/.exec(path)
  return (match?.[1] ?? '').toLowerCase()
}

function onTextInput(): void {
  if (status.value === 'error') {
    status.value = 'idle'
    apiErrorMessage.value = ''
  }
  submitHint.value = ''
}

function toastAndStop(message: string): boolean {
  toastError(message)
  return false
}

function validateChosen(item: ChosenMedia): boolean {
  if (!item.path) return false
  const ext = extOf(item.path)
  if (item.kind === 'image') {
    if (!IMAGE_EXTS.includes(ext)) return toastAndStop('图片仅支持 JPG、PNG、WebP 格式')
    if (item.size > MAX_IMAGE_BYTES) return toastAndStop('单张图片不能超过 10MB')
    return true
  }
  if (!VIDEO_EXTS.includes(ext)) return toastAndStop('视频仅支持 MP4 格式')
  if (item.size > MAX_VIDEO_BYTES) return toastAndStop('单个视频不能超过 50MB')
  return true
}

function pushMedia(chosen: ChosenMedia): void {
  const draft: MediaDraft = {
    localId: `media_${Date.now()}_${sequence++}`,
    tempPath: chosen.path,
    previewPath: chosen.path,
    kind: chosen.kind,
    size: chosen.size,
    status: 'uploading',
    progress: 0,
  }
  mediaItems.value = [...mediaItems.value, draft]
  pendingQueue.push(draft.localId)
}

function addChosen(list: ChosenMedia[]): void {
  if (list.length === 0) return
  const videos = list.filter((item) => item.kind === 'video')
  const images = list.filter((item) => item.kind === 'image')

  if (videos.length > 0) {
    if (list.length > 1 || mediaItems.value.length > 0) {
      toastError('视频只能单独发布 1 个，不能与图片混合')
      return
    }
    if (!validateChosen(videos[0])) return
    pushMedia(videos[0])
  } else {
    if (mediaItems.value.some((item) => item.kind === 'video')) {
      toastError('已选择视频，不能再添加图片')
      return
    }
    if (mediaItems.value.length + images.length > MAX_IMAGES) {
      toastError(`图片最多 ${MAX_IMAGES} 张`)
      return
    }
    for (const image of images) {
      if (!validateChosen(image)) return
    }
    for (const image of images) pushMedia(image)
  }
  void processQueue()
}

function chooseMedia(): void {
  if (!canAddMedia.value) return
  const remaining = MAX_IMAGES - mediaItems.value.length
  if (remaining <= 0) return
  // 微信端可同时选择图片和视频；其他端（如 H5）退回图片选择
  if (typeof uni.chooseMedia === 'function') {
    uni.chooseMedia({
      count: remaining,
      mediaType: ['image', 'video'],
      sourceType: ['album', 'camera'],
      sizeType: ['original', 'compressed'],
      success: (res) => {
        const files = (res.tempFiles ?? []).map((file) => {
          const record = file as { tempFilePath?: string; fileType?: string; size?: number }
          return {
            path: record.tempFilePath ?? '',
            kind: (record.fileType === 'video' ? 'video' : 'image') as MediaKind,
            size: Number(record.size ?? 0),
          }
        })
        addChosen(files)
      },
    })
    return
  }
  uni.chooseImage({
    count: remaining,
    sizeType: ['original', 'compressed'],
    sourceType: ['album', 'camera'],
    success: (res) => {
      const rawFiles = res.tempFiles
      const files = (Array.isArray(rawFiles) ? rawFiles : [rawFiles]).map((file) => ({
        path: (file as { path?: string }).path ?? '',
        kind: 'image' as MediaKind,
        size: Number((file as { size?: number }).size ?? 0),
      }))
      addChosen(files)
    },
  })
}

async function uploadOne(item: MediaDraft): Promise<void> {
  try {
    const result = await uploadMedia(item.tempPath, (percent) => {
      item.progress = percent
    })
    item.mediaId = result.mediaId
    item.url = result.url
    item.status = 'done'
    item.progress = 100
  } catch (error) {
    item.status = 'failed'
    item.error = describeError(error)
  }
}

async function processQueue(): Promise<void> {
  if (queueRunning) return
  queueRunning = true
  try {
    while (pendingQueue.length > 0) {
      const id = pendingQueue.shift() as string
      const item = mediaItems.value.find((entry) => entry.localId === id)
      if (!item || item.status !== 'uploading') continue
      await uploadOne(item)
    }
  } finally {
    queueRunning = false
  }
}

function retryMedia(item: MediaDraft): void {
  if (item.status !== 'failed') return
  item.status = 'uploading'
  item.progress = 0
  item.error = ''
  pendingQueue.push(item.localId)
  void processQueue()
}

function removeMedia(item: MediaDraft): void {
  mediaItems.value = mediaItems.value.filter((entry) => entry.localId !== item.localId)
}

function addTag(raw: string): boolean {
  const name = raw.trim()
  if (!name) {
    tagError.value = '标签不能为空'
    return false
  }
  const length = countCodePoints(name)
  if (length < 1 || length > 20) {
    tagError.value = '标签长度需为 1–20 个字符'
    return false
  }
  if (tags.value.includes(name)) {
    tagError.value = '标签已存在'
    return false
  }
  if (tags.value.length >= MAX_TAGS) {
    tagError.value = `最多添加 ${MAX_TAGS} 个标签`
    return false
  }
  tags.value = [...tags.value, name]
  tagError.value = ''
  if (suggestion.value) {
    suggestion.value = {
      ...suggestion.value,
      suggestedTags: (suggestion.value.suggestedTags ?? []).filter((tag) => tag !== name),
    }
  }
  return true
}

function addTagDraft(): void {
  if (addTag(tagDraft.value)) tagDraft.value = ''
}

function removeTag(tag: string): void {
  tags.value = tags.value.filter((item) => item !== tag)
  tagError.value = ''
}

async function requestSuggestions(): Promise<void> {
  if (suggestLoading.value) return
  if (!text.value.trim()) {
    suggestError.value = '请先填写动态正文'
    return
  }
  suggestLoading.value = true
  suggestError.value = ''
  try {
    suggestion.value = await suggestPostText(text.value, tags.value, Math.max(1, MAX_TAGS - tags.value.length))
  } catch (error) {
    suggestError.value = describeError(error)
    suggestion.value = null
  } finally {
    suggestLoading.value = false
  }
}

function adoptText(): void {
  const suggested = suggestion.value?.suggestedText
  if (!suggested) return
  text.value = suggested
  suggestion.value = suggestion.value ? { ...suggestion.value, suggestedText: '' } : null
}

function adoptTag(tag: string): void {
  if (addTag(tag)) {
    // addTag 已把该标签从建议列表移除
  }
}

function dismissSuggestion(): void {
  suggestion.value = null
}

async function submit(): Promise<void> {
  if (submitting.value) return
  submitHint.value = ''

  if (mediaItems.value.some((item) => item.status === 'uploading')) {
    submitHint.value = '媒体正在上传，请稍候再发布'
    return
  }
  if (mediaItems.value.some((item) => item.status === 'failed')) {
    submitHint.value = '有媒体上传失败，请点击重试或删除后再发布'
    return
  }

  const mediaIds = mediaItems.value
    .filter((item) => item.status === 'done' && typeof item.mediaId === 'number')
    .map((item) => item.mediaId as number)
  const validation = validateEditedText(text.value, mediaIds.length)
  if (!validation.valid) {
    submitHint.value = validation.message
    return
  }

  status.value = 'submitting'
  submitting.value = true
  apiErrorMessage.value = ''
  try {
    const created = await getPostApi().create({
      text: validation.normalized,
      mediaIds,
      tags: tags.value,
    })
    createdPostId.value = created.id
    status.value = 'success'
    text.value = ''
    tags.value = []
    tagDraft.value = ''
    mediaItems.value = []
    pendingQueue.length = 0
    suggestion.value = null
    submitHint.value = ''
  } catch (error) {
    apiErrorMessage.value = describeError(error)
    status.value = 'error'
  } finally {
    submitting.value = false
  }
}

function continuePublishing(): void {
  status.value = 'idle'
  createdPostId.value = null
  apiErrorMessage.value = ''
}

function openMyPosts(): void {
  const pages = getCurrentPages()
  const previous = pages[pages.length - 2]

  if (previous?.route === 'pages/my-posts/index') {
    uni.navigateBack()
    return
  }

  uni.redirectTo({ url: '/pages/my-posts/index' })
}
</script>

<style scoped>
.page-shell {
  min-height: 100vh;
  max-width: 960px;
  margin: 0 auto;
  padding: 28rpx 28rpx 54rpx;
  background:
    radial-gradient(circle at 0% 0%, rgba(255, 143, 184, 0.12), transparent 30%),
    #fff7fa;
}

.page-content {
  display: flex;
  flex-direction: column;
  gap: 24rpx;
  margin-top: 8rpx;
}

.card {
  padding: 34rpx;
  border: 1rpx solid #e4e8ef;
  border-radius: 28rpx;
  background: #ffffff;
  box-shadow: 0 18rpx 60rpx rgba(27, 39, 71, 0.08);
}

.section-heading {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 24rpx;
  margin-bottom: 24rpx;
}

.section-heading__title,
.section-heading__hint {
  display: block;
}

.section-heading__title {
  color: #172033;
  font-size: 32rpx;
  font-weight: 800;
}

.section-heading__hint {
  margin-top: 8rpx;
  color: #7a8496;
  font-size: 23rpx;
  line-height: 1.5;
}

.counter {
  flex: 0 0 auto;
  color: #7a8496;
  font-size: 22rpx;
  font-variant-numeric: tabular-nums;
}

.counter--danger {
  color: #c4323d;
  font-weight: 700;
}

.post-input {
  width: 100%;
  min-height: 300rpx;
  padding: 26rpx;
  color: #20293a;
  border: 1rpx solid #d8deea;
  border-radius: 20rpx;
  background: #fbfcff;
  font-size: 29rpx;
  line-height: 1.7;
  box-sizing: border-box;
}

.post-input__placeholder {
  color: #a1a9b6;
}

.section-label {
  font-size: 25rpx;
  font-weight: 700;
  color: #2a3245;
}

.field-error {
  display: block;
  margin-top: 12rpx;
  color: #c4323d;
  font-size: 23rpx;
}

.media-section,
.tag-section,
.suggest-section {
  margin-top: 28rpx;
  padding-top: 24rpx;
  border-top: 1rpx solid #edf0f5;
}

.media-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 16rpx;
}

.media-hint {
  font-size: 20rpx;
  color: #8b95a5;
}

.media-grid {
  display: flex;
  flex-wrap: wrap;
  gap: 10rpx;
  margin-top: 16rpx;
}

.media-item {
  position: relative;
  width: calc(33.33% - 7rpx);
  height: 190rpx;
  border-radius: 14rpx;
  overflow: hidden;
  background: #eef0f4;
}

.media-item__content {
  width: 100%;
  height: 100%;
  display: block;
}

.media-item__remove {
  position: absolute;
  right: 6rpx;
  top: 6rpx;
  width: 40rpx;
  height: 40rpx;
  display: flex;
  align-items: center;
  justify-content: center;
  border-radius: 50%;
  background: rgba(20, 24, 35, 0.62);
  color: #ffffff;
  font-size: 28rpx;
  line-height: 1;
  z-index: 2;
}

.media-item__badge {
  position: absolute;
  left: 8rpx;
  top: 8rpx;
  padding: 0 10rpx;
  border-radius: 8rpx;
  background: rgba(20, 24, 35, 0.6);
  color: #ffffff;
  font-size: 19rpx;
}

.media-item__mask {
  position: absolute;
  inset: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 8rpx;
  background: rgba(20, 24, 35, 0.55);
}

.media-item__mask--failed {
  background: rgba(180, 40, 48, 0.72);
}

.media-item__mask-text {
  color: #ffffff;
  font-size: 20rpx;
  text-align: center;
  line-height: 1.4;
}

.media-add {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 6rpx;
  margin-top: 14rpx;
  height: 150rpx;
  border: 1rpx dashed #d8deea;
  border-radius: 16rpx;
  background: #fbfcff;
}

.media-add__icon {
  font-size: 40rpx;
  color: #9aa2b1;
  line-height: 1;
}

.media-add__text {
  font-size: 22rpx;
  color: #7a8496;
}

.tag-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
}

.tag-count {
  font-size: 22rpx;
  color: #8b95a5;
}

.tag-list {
  display: flex;
  flex-wrap: wrap;
  gap: 10rpx;
  margin-top: 14rpx;
}

.tag-chip {
  display: flex;
  align-items: center;
  gap: 8rpx;
  padding: 6rpx 14rpx;
  border-radius: 999rpx;
  background: #fff0f5;
  color: #e75480;
  font-size: 23rpx;
}

.tag-chip__remove {
  color: #c06a8a;
  font-size: 24rpx;
}

.tag-input-row {
  display: flex;
  gap: 12rpx;
  margin-top: 16rpx;
}

.tag-input {
  flex: 1;
  height: 72rpx;
  padding: 0 20rpx;
  border: 1rpx solid #e3e8f1;
  border-radius: 14rpx;
  background: #fbfcff;
  font-size: 25rpx;
  color: #1d2129;
}

.tag-add-btn {
  flex: 0 0 auto;
  display: flex;
  align-items: center;
  justify-content: center;
  height: 72rpx;
  padding: 0 28rpx;
  border-radius: 14rpx;
  background: #fff0f5;
  color: #e75480;
  font-size: 24rpx;
  font-weight: 600;
}

.tag-preset-row {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10rpx;
  margin-top: 14rpx;
}

.tag-preset-label {
  font-size: 21rpx;
  color: #8b95a5;
}

.tag-preset {
  padding: 4rpx 16rpx;
  border-radius: 999rpx;
  background: #f4f6fa;
  color: #5a6477;
  font-size: 22rpx;
}

.tag-preset--disabled {
  opacity: 0.45;
}

.tag-preset--suggest {
  background: #eef3ff;
  color: #4e6bd8;
}

.suggest-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.suggest-btn {
  padding: 8rpx 24rpx;
  border-radius: 999rpx;
  background: linear-gradient(135deg, #ff8fb8, #ff5c93);
  color: #ffffff;
  font-size: 23rpx;
  font-weight: 600;
}

.suggest-btn--disabled {
  opacity: 0.5;
}

.suggest-hint {
  display: block;
  margin-top: 10rpx;
  font-size: 21rpx;
  color: #8b95a5;
  line-height: 1.5;
}

.suggest-panel {
  margin-top: 16rpx;
  padding: 20rpx;
  border-radius: 16rpx;
  background: #fafbfd;
  border: 1rpx solid #e9edf4;
}

.suggest-block + .suggest-block {
  margin-top: 16rpx;
}

.suggest-block__label {
  display: block;
  font-size: 21rpx;
  color: #8b95a5;
}

.suggest-block__content {
  display: block;
  margin-top: 6rpx;
  font-size: 26rpx;
  line-height: 1.6;
  color: #2a3245;
}

.suggest-block__actions {
  display: flex;
  gap: 24rpx;
  margin-top: 10rpx;
}

.mini-link {
  font-size: 23rpx;
  color: #e75480;
  font-weight: 600;
}

.mini-link--muted {
  color: #8b95a5;
  font-weight: 400;
}

.suggest-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 10rpx;
  margin-top: 10rpx;
}

.suggest-empty {
  font-size: 22rpx;
  color: #8b95a5;
}

.feedback {
  margin-top: 24rpx;
}

.primary-button,
.secondary-button {
  width: 100%;
  margin: 26rpx 0 0;
  padding: 24rpx 30rpx;
  border-radius: 18rpx;
  font-size: 28rpx;
  font-weight: 750;
  line-height: 1.2;
}

.primary-button {
  color: #ffffff;
  background: linear-gradient(135deg, #3159f4, #557cff);
  box-shadow: 0 12rpx 28rpx rgba(51, 92, 255, 0.22);
}

.primary-button[disabled] {
  opacity: 0.58;
  box-shadow: none;
}

.secondary-button {
  color: #2748ad;
  background: #fff0f5;
}

.success-actions {
  display: flex;
  gap: 16rpx;
}

.success-actions .primary-button,
.success-actions .secondary-button {
  flex: 1;
}

.text-button {
  margin: 0;
  padding: 18rpx;
  color: #58647a;
  background: transparent;
  font-size: 24rpx;
}
</style>
