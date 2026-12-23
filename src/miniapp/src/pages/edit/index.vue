<template>
  <view class="page-shell">
    <AppHeader eyebrow="校园日记" title="编辑动态" description="调整文字、媒体和标签，你的原内容会按修改保留。" />
    <view class="page-content">
      <view v-if="loadStatus === 'loading'" class="card loading-card">
        <view class="loading-card__spinner" />
        <text class="loading-card__text">正在读取动态…</text>
      </view>

      <template v-else-if="loadStatus === 'error'">
        <StatusPanel tone="error" title="无法编辑此动态" :message="loadError" />
        <button class="secondary-button" @tap="goBack">返回我的动态</button>
      </template>

      <view v-else-if="post" class="card">
        <view class="section-heading">
          <view>
            <text class="section-heading__title">动态正文</text>
            <text class="section-heading__hint">原媒体和标签保持原样，除非你明确修改它们。</text>
          </view>
          <text :class="['counter', { 'counter--danger': textLength > POST_TEXT_MAX_LENGTH }]">
            {{ textLength }} / {{ POST_TEXT_MAX_LENGTH }}
          </text>
        </view>

        <textarea
          v-model="text"
          class="post-input"
          :disabled="saveStatus === 'submitting'"
          :maxlength="-1"
          placeholder="请输入动态正文"
          placeholder-class="post-input__placeholder"
          @input="handleTextInput"
        />
        <text v-if="validationMessage" class="field-error">{{ validationMessage }}</text>

        <!-- 媒体：保留原媒体，仅用户删除或新增时变更 -->
        <view class="media-section">
          <view class="media-head">
            <text class="section-label">图片 / 视频</text>
            <text class="media-hint">图片最多 9 张（单张 ≤{{ POST_IMAGE_MAX_MB }} MB），视频 1 个（≤50MB）</text>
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
                <text class="media-item__mask-text">{{ item.progress === 0 ? '准备上传…' : item.progress === 99 ? '等待服务器确认…' : item.progress + '%' }}</text>
              </view>
              <view v-else-if="item.status === 'failed'" class="media-item__mask media-item__mask--failed" @tap.stop="retryMedia(item)">
                <text class="media-item__mask-text">上传失败，点击重试</text>
              </view>
            </view>
          </view>
          <text v-if="mediaItems.length === 0" class="media-empty">暂无媒体，可以添加图片或视频</text>
          <view v-if="canAddMedia" class="media-add-options">
            <view class="media-add" @tap="chooseMedia('image')">
              <text class="media-add__icon">＋</text>
              <text class="media-add__text">添加图片</text>
            </view>
            <view v-if="mediaItems.length === 0" class="media-add" @tap="chooseMedia('video')">
              <text class="media-add__icon">＋</text>
              <text class="media-add__text">添加视频</text>
            </view>
          </view>
          <view v-if="canAddMedia && mediaItems.length === 0" class="video-compress-option">
            <switch :checked="compressVideo" color="#2f7d62" @change="toggleVideoCompression" />
            <view class="video-compress-option__copy">
              <text class="video-compress-option__title">视频轻度压缩</text>
              <text class="video-compress-option__hint">仅预计能省时才使用，设备不支持或收益低时保留原片</text>
            </view>
          </view>
        </view>

        <!-- 标签：保留原标签，仅删除或新增时变更 -->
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
              :disabled="saveStatus === 'submitting'"
              @confirm="addTagDraft"
            />
            <view class="tag-add-btn" @tap="addTagDraft">添加</view>
          </view>
          <text v-if="tagError" class="field-error">{{ tagError }}</text>
        </view>

        <StatusPanel
          v-if="saveStatus === 'success'"
          class="feedback"
          tone="success"
          title="修改已保存"
          message="修改已保存，可以在“我的动态”里查看。"
        />

        <StatusPanel
          v-if="saveStatus === 'error'"
          class="feedback"
          tone="error"
          title="保存失败"
          :message="saveErrorMessage"
        />

        <text v-if="submitHint" class="field-error">{{ submitHint }}</text>

        <view v-if="saveStatus !== 'success'" class="form-actions">
          <button class="secondary-button" :disabled="saveStatus === 'submitting'" @tap="goBack">取消</button>
          <button class="primary-button" :disabled="saveStatus === 'submitting'" @tap="save">
            {{ saveStatus === 'submitting' ? '保存中…' : '保存修改' }}
          </button>
        </view>

        <button v-else class="primary-button" @tap="goBack">返回我的动态</button>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import AppHeader from '@/components/AppHeader.vue'
import { computed, ref } from 'vue'
import { onLoad } from '@dcloudio/uni-app'
import StatusPanel from '@/components/StatusPanel.vue'
import { ensureCurrentUser, getPostApi } from '@/api/runtime'
import { uploadMedia } from '@/api/media'
import { describeError } from '@/api/errors'
import { absoluteMediaUrl } from '@/config/env'
import type { EditPostRequest, PostView } from '@/api/types'
import { countCodePoints, POST_TEXT_MAX_LENGTH, validateEditedText } from '@/utils/postRules'
import { getErrorMessage } from '@/utils/errors'
import { toastError } from '@/utils/feedback'
import { chosenMediaFormatError, POST_IMAGE_MAX_MB, type ChosenMediaInfo as ChosenMedia } from '@/utils/mediaRules'
import { choosePostMedia } from '@/utils/choosePostMedia'

type LoadStatus = 'loading' | 'ready' | 'error'
type SaveStatus = 'idle' | 'submitting' | 'success' | 'error'
type MediaKind = 'image' | 'video'
type UploadStatus = 'uploading' | 'done' | 'failed'

interface MediaDraft {
  localId: string
  fileName?: string
  tempPath: string
  previewPath: string
  kind: MediaKind
  status: UploadStatus
  progress: number
  mediaId?: number
}

const MAX_IMAGES = 9
const MAX_IMAGE_BYTES = POST_IMAGE_MAX_MB * 1024 * 1024
const MAX_VIDEO_BYTES = 50 * 1024 * 1024
const MAX_TAGS = 5

const post = ref<PostView | null>(null)
const text = ref('')
const tags = ref<string[]>([])
const tagDraft = ref('')
const tagError = ref('')
const mediaItems = ref<MediaDraft[]>([])
const compressVideo = ref(false)
const originalMediaIds = ref<number[]>([])
const originalTags = ref<string[]>([])
const loadStatus = ref<LoadStatus>('loading')
const saveStatus = ref<SaveStatus>('idle')
const loadError = ref('')
const saveErrorMessage = ref('')
const submitHint = ref('')
const validationAttempted = ref(false)

let sequence = 0
const pendingQueue: string[] = []
const MAX_PARALLEL_UPLOADS = 2
let activeUploads = 0

const textLength = computed(() => countCodePoints(text.value))
const canAddMedia = computed(
  () => !mediaItems.value.some((item) => item.kind === 'video') && mediaItems.value.length < MAX_IMAGES,
)
const validationMessage = computed(() => {
  if (!validationAttempted.value || !post.value) return ''
  const result = validateEditedText(text.value, mediaItems.value.length)
  return result.valid ? '' : result.message
})

onLoad((options) => {
  const rawId = options?.id
  const postId = Number(rawId)
  if (!rawId || !Number.isInteger(postId) || postId < 1) {
    loadStatus.value = 'error'
    loadError.value = '缺少有效的动态内容'
    return
  }
  void loadPost(postId)
})

function toAbsolute(raw: string | null | undefined): string {
  const value = (raw ?? '').trim()
  if (!value) return ''
  return /^https?:\/\//i.test(value) ? value : absoluteMediaUrl(value)
}

async function loadPost(postId: number): Promise<void> {
  loadStatus.value = 'loading'
  loadError.value = ''

  try {
    const currentUser = await ensureCurrentUser()
    const result = await getPostApi().detail(postId)
    if (result.author.id !== currentUser.id) {
      throw new Error('只能编辑本人动态')
    }
    post.value = result
    text.value = result.text
    tags.value = [...(result.tags ?? [])]
    originalTags.value = [...(result.tags ?? [])]
    originalMediaIds.value = (result.media ?? []).map((item) => item.id)
    mediaItems.value = (result.media ?? []).map((item, index) => ({
      localId: `existing_${item.id}_${index}`,
      tempPath: '',
      previewPath: toAbsolute(item.previewUrl) || toAbsolute(item.url),
      kind: item.type === 'VIDEO' ? 'video' : 'image',
      status: 'done',
      progress: 100,
      mediaId: item.id,
    }))
    loadStatus.value = 'ready'
  } catch (error) {
    loadError.value = getErrorMessage(error)
    loadStatus.value = 'error'
  }
}

function handleTextInput(): void {
  if (saveStatus.value === 'error') {
    saveStatus.value = 'idle'
    saveErrorMessage.value = ''
  }
  submitHint.value = ''
}

function validateChosen(item: ChosenMedia): boolean {
  if (!item.path) return false
  const formatError = chosenMediaFormatError(item)
  if (formatError) {
    toastError(formatError)
    return false
  }
  const limit = item.kind === 'image' ? MAX_IMAGE_BYTES : MAX_VIDEO_BYTES
  if (item.size > limit) {
    toastError(item.kind === 'image' ? '单张图片不能超过 30 MB' : '单个视频不能超过 50MB')
    return false
  }
  return true
}


function pushMedia(chosen: ChosenMedia): void {
  const draft: MediaDraft = {
    localId: `media_${Date.now()}_${sequence++}`,
    fileName: chosen.name,
    tempPath: chosen.path,
    previewPath: chosen.path,
    kind: chosen.kind,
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
  processQueue()
}

function chooseMedia(kind: MediaKind): void {
  if (!canAddMedia.value || (kind === 'video' && mediaItems.value.length > 0)) return
  choosePostMedia(kind, MAX_IMAGES - mediaItems.value.length, addChosen, { compressVideo: compressVideo.value })
}

function toggleVideoCompression(event: Event): void {
  const detail = (event as Event & { detail?: { value?: boolean } }).detail
  compressVideo.value = Boolean(detail?.value)
}

async function uploadOne(item: MediaDraft): Promise<void> {
  try {
    const result = await uploadMedia(item.tempPath, (percent) => {
      item.progress = percent
    }, item.fileName)
    item.mediaId = result.mediaId
    item.status = 'done'
    item.progress = 100
  } catch (error) {
    item.status = 'failed'
    toastError(describeError(error))
  }
}

function processQueue(): void {
  while (activeUploads < MAX_PARALLEL_UPLOADS && pendingQueue.length > 0) {
    const id = pendingQueue.shift()
    const item = mediaItems.value.find((entry) => entry.localId === id)
    if (!item || item.status !== 'uploading') continue
    activeUploads += 1
    void uploadOne(item).finally(() => {
      activeUploads -= 1
      processQueue()
    })
  }
}

function retryMedia(item: MediaDraft): void {
  if (item.status !== 'failed') return
  item.status = 'uploading'
  item.progress = 0
  pendingQueue.push(item.localId)
  processQueue()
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
  return true
}

function addTagDraft(): void {
  if (addTag(tagDraft.value)) tagDraft.value = ''
}

function removeTag(tag: string): void {
  tags.value = tags.value.filter((item) => item !== tag)
  tagError.value = ''
}

async function save(): Promise<void> {
  if (!post.value || saveStatus.value === 'submitting') return
  submitHint.value = ''

  if (mediaItems.value.some((item) => item.status === 'uploading')) {
    submitHint.value = '媒体正在上传，请稍候再保存'
    return
  }
  if (mediaItems.value.some((item) => item.status === 'failed')) {
    submitHint.value = '有媒体上传失败，请点击重试或删除后再保存'
    return
  }

  validationAttempted.value = true
  const mediaIds = mediaItems.value
    .filter((item) => item.status === 'done' && typeof item.mediaId === 'number')
    .map((item) => item.mediaId as number)
  const validation = validateEditedText(text.value, mediaIds.length)
  if (!validation.valid) return

  const mediaChanged = JSON.stringify(mediaIds) !== JSON.stringify(originalMediaIds.value)
  const tagsChanged = JSON.stringify(tags.value) !== JSON.stringify(originalTags.value)

  const patch: EditPostRequest = { text: validation.normalized }
  if (mediaChanged) patch.mediaIds = mediaIds
  if (tagsChanged) patch.tags = tags.value

  saveStatus.value = 'submitting'
  saveErrorMessage.value = ''

  try {
    const updated = await getPostApi().edit(post.value.id, patch)
    post.value = updated
    text.value = updated.text
    tags.value = [...(updated.tags ?? [])]
    originalTags.value = [...(updated.tags ?? [])]
    originalMediaIds.value = (updated.media ?? []).map((item) => item.id)
    mediaItems.value = (updated.media ?? []).map((item, index) => ({
      localId: `existing_${item.id}_${index}`,
      tempPath: '',
      previewPath: toAbsolute(item.previewUrl) || toAbsolute(item.url),
      kind: item.type === 'VIDEO' ? 'video' : 'image',
      status: 'done',
      progress: 100,
      mediaId: item.id,
    }))
    saveStatus.value = 'success'
  } catch (error) {
    saveErrorMessage.value = getErrorMessage(error)
    saveStatus.value = 'error'
  }
}

function goBack(): void {
  uni.navigateBack({
    fail: () => {
      uni.redirectTo({ url: '/pages/my-posts/index' })
    },
  })
}
</script>

<style scoped>
.page-shell {
  min-height: 100vh;
  max-width: 960px;
  margin: 0 auto;
  padding: 32rpx 32rpx calc(72rpx + env(safe-area-inset-bottom));
  background: var(--page-background);
}

.page-content {
  display: flex;
  flex-direction: column;
  gap: 22rpx;
  margin-top: 8rpx;
}

.card {
  padding: 34rpx;
  border: 1rpx solid #e8efee;
  border-radius: 28rpx;
  background: #ffffff;
  box-shadow: 0 18rpx 60rpx rgba(27, 71, 71, 0.08);
}

.loading-card {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 18rpx;
  min-height: 180rpx;
}

.loading-card__spinner {
  width: 30rpx;
  height: 30rpx;
  border: 4rpx solid #e5f6ef;
  border-top-color: var(--primary);
  border-radius: 50%;
  animation: spin 0.8s linear infinite;
}

.loading-card__text {
  color: #536e70;
  font-size: 24rpx;
}

@keyframes spin {
  to {
    transform: rotate(360deg);
  }
}

.section-heading {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 24rpx;
  margin-bottom: 18rpx;
}

.section-heading__title,
.section-heading__hint {
  display: block;
}

.section-heading__title {
  color: #15373a;
  font-size: 31rpx;
  font-weight: 800;
}

.section-heading__hint {
  margin-top: 7rpx;
  color: #536e70;
  font-size: 22rpx;
  line-height: 1.5;
}

.counter {
  flex: 0 0 auto;
  color: #536e70;
  font-size: 22rpx;
}

.counter--danger {
  color: #c4323d;
  font-weight: 700;
}

.post-input {
  width: 100%;
  min-height: 300rpx;
  padding: 26rpx;
  color: #15373a;
  border: 1rpx solid #e8efee;
  border-radius: 20rpx;
  background: #f7faf9;
  font-size: 29rpx;
  line-height: 1.7;
  box-sizing: border-box;
}

.post-input__placeholder {
  color: #a5b7b7;
}

.section-label {
  font-size: 25rpx;
  font-weight: 700;
  color: #15373a;
}

.field-error {
  display: block;
  margin-top: 12rpx;
  color: #c4323d;
  font-size: 23rpx;
}

.media-section,
.tag-section {
  margin-top: 28rpx;
  padding-top: 24rpx;
  border-top: 1rpx solid #e8efee;
}

.media-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 16rpx;
}

.media-hint {
  font-size: 20rpx;
  color: #7a9091;
}

.media-empty {
  display: block;
  margin-top: 14rpx;
  font-size: 22rpx;
  color: #7a9091;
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
  background: #eef5f4;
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

.media-add-options {
  display: flex;
  gap: 12rpx;
}

.media-add {
  flex: 1;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 6rpx;
  margin-top: 14rpx;
  height: 150rpx;
  border: 1rpx dashed #e8efee;
  border-radius: 16rpx;
  background: #f7faf9;
}

.media-add__icon {
  font-size: 40rpx;
  color: #789091;
  line-height: 1;
}

.media-add__text {
  font-size: 22rpx;
  color: #536e70;
}

.video-compress-option {
  display: flex;
  align-items: flex-start;
  gap: 12rpx;
  margin-top: 18rpx;
  padding: 14rpx 16rpx;
  border-radius: 14rpx;
  background: #f5faf8;
}

.video-compress-option__copy {
  display: flex;
  flex: 1;
  flex-direction: column;
  gap: 4rpx;
}

.video-compress-option__title {
  color: #315f55;
  font-size: 23rpx;
}

.video-compress-option__hint {
  color: #718686;
  font-size: 19rpx;
  line-height: 1.45;
}

.tag-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
}

.tag-count {
  font-size: 22rpx;
  color: #7a9091;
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
  background: var(--primary-soft);
  color: var(--primary);
  font-size: 23rpx;
}

.tag-chip__remove {
  color: var(--primary);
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
  border: 1rpx solid #e8efee;
  border-radius: 14rpx;
  background: #f7faf9;
  font-size: 25rpx;
  color: #15373a;
}

.tag-add-btn {
  flex: 0 0 auto;
  display: flex;
  align-items: center;
  justify-content: center;
  height: 72rpx;
  padding: 0 28rpx;
  border-radius: 14rpx;
  background: var(--primary-soft);
  color: var(--primary);
  font-size: 24rpx;
  font-weight: 600;
}

.feedback {
  margin-top: 24rpx;
}

.form-actions {
  display: flex;
  gap: 16rpx;
  margin-top: 28rpx;
}

.form-actions button,
.card > .primary-button,
.secondary-button {
  flex: 1;
  margin: 0;
  padding: 22rpx 26rpx;
  border-radius: 17rpx;
  font-size: 26rpx;
  font-weight: 750;
}

.primary-button {
  color: #ffffff;
  background: var(--brand-gradient);
  box-shadow: 0 12rpx 28rpx rgba(17, 84, 80, 0.14);
}

.primary-button[disabled],
.secondary-button[disabled] {
  opacity: 0.56;
}

.secondary-button {
  color: #536e70;
  background: #f1f5f4;
}

.card > .primary-button {
  width: 100%;
  margin-top: 28rpx;
}
</style>
