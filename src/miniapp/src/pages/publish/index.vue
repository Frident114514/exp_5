<template>
  <view class="page-shell">
    <AppHeader eyebrow="校园日记" title="发布动态" description="记录校园里的新鲜事，图文和视频都可以分享。" />
    <view class="page-content">
      <view class="card">
        <view class="section-heading">
          <view>
            <text class="section-heading__title">动态正文</text>
            <text class="section-heading__hint">先写下想分享的内容，再补充图片或视频。</text>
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

        <!-- 动态类型：求助/缺人/失物需要后端的互助与预约数据 -->
        <view class="kind-section">
          <text class="section-label">动态类型</text>
          <view class="kind-row">
            <view
              v-for="option in KIND_OPTIONS"
              :key="option.value"
              class="kind-chip"
              :class="{ 'kind-chip--active': kind === option.value }"
              @tap="selectKind(option.value)"
            >
              {{ option.label }}
            </view>
          </view>
          <text class="kind-hint">{{ kindHint }}</text>
        </view>

        <!-- 缺人/失物的报名预约设置 -->
        <view v-if="needsAppointment" class="appointment-section">
          <view class="appointment-head">
            <text class="section-label">报名设置</text>
            <text class="appointment-hint">待审核不占名额，审核通过后才占名额</text>
          </view>

          <view class="field-row">
            <text class="field-label">公开时间</text>
            <view class="picker-group">
              <picker mode="date" :value="publishDate" @change="onPublishDate">
                <view class="picker">{{ publishDate }}</view>
              </picker>
              <picker mode="time" :value="publishTime" @change="onPublishTime">
                <view class="picker">{{ publishTime }}</view>
              </picker>
            </view>
          </view>

          <view class="field-row">
            <text class="field-label">截止时间</text>
            <view class="picker-group">
              <picker mode="date" :value="deadlineDate" @change="onDeadlineDate">
                <view class="picker">{{ deadlineDate }}</view>
              </picker>
              <picker mode="time" :value="deadlineTime" @change="onDeadlineTime">
                <view class="picker">{{ deadlineTime }}</view>
              </picker>
            </view>
          </view>
          <text v-if="kind === 'LOST_FOUND'" class="kind-hint">
            失物招领不按截止时间自动关闭，由你在详情页手动标记已找回或关闭。
          </text>

          <template v-if="kind === 'HELP_WANTED'">
            <view class="field-row">
              <text class="field-label">人数上限</text>
              <input
                v-model="capacity"
                class="field-input field-input--number"
                type="number"
                maxlength="4"
                placeholder="招募人数"
              />
            </view>
            <view class="field-row field-row--column">
              <text class="field-label">允许账号（可选，逗号分隔）</text>
              <input
                v-model="allowedAccountsText"
                class="field-input"
                placeholder="仅这些账号可报名；留空表示不限"
              />
            </view>
            <view class="field-row field-row--column">
              <text class="field-label">条件说明（可选）</text>
              <textarea
                v-model="conditionNote"
                class="field-textarea"
                maxlength="500"
                placeholder="年级、专业、技能等，供报名者参考（最多 500 字）"
              />
            </view>
          </template>

          <text v-if="appointmentError" class="field-error">{{ appointmentError }}</text>
        </view>

        <!-- 媒体：图片最多 9 张，视频 1 个 -->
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
                <text class="media-item__mask-text">{{ item.error || '上传失败' }} · 点击重试</text>
              </view>
            </view>
          </view>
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
          <picker :range="writingStyles" range-key="label" :value="writingStyleIndex" @change="writingStyleIndex = Number($event.detail.value)">
            <view>文案风格：{{ writingStyles[writingStyleIndex].label }} ▾</view>
          </picker>
          <view class="suggest-head">
            <text class="section-label">文案与标签建议</text>
            <view
              class="suggest-btn"
              :class="{ 'suggest-btn--disabled': suggestLoading || !!suggestBlock }"
              @tap="requestSuggestions('draft')"
            >
              {{ suggestLoading ? (textOnly ? '按文字改写中…' : '生成中…') : '获取建议' }}
            </view>
          </view>
          <text class="suggest-hint">建议仅供参考，需你点“采用”后才会修改草稿，不会自动替换</text>
          <text v-if="suggestError" class="field-error">{{ suggestError }}</text>
          <view v-if="suggestion || canRetryText" class="suggest-panel">
            <text v-if="suggestion && textOnly && suggestion.engineMode === 'LLM'" class="suggest-source">仅根据文字生成，未参考图片或视频</text>
            <text v-if="suggestionNotice" class="suggest-empty">{{ suggestionNotice }}</text>
            <view v-else-if="suggestion && suggestion.suggestedText?.trim()" class="suggest-block">
              <text class="suggest-block__label">文案建议</text>
              <text class="suggest-block__content">{{ suggestion.suggestedText }}</text>
              <view class="suggest-block__actions">
                <text class="mini-link" @tap="adoptText">采用</text>
                <text class="mini-link mini-link--muted" @tap="dismissSuggestion">不用</text>
              </view>
            </view>
            <view v-if="canRetryText" class="suggest-retry">
              <button class="suggest-retry__button" @tap="requestSuggestions('text')">只按文字改写</button>
              <text class="suggest-hint">保留已上传的图片或视频，按当前风格重新生成。</text>
            </view>
            <view v-if="suggestion && suggestion.suggestedTags && suggestion.suggestedTags.length" class="suggest-block">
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
              v-if="suggestion && !suggestionNotice && !suggestion.suggestedText?.trim() && (!suggestion.suggestedTags || suggestion.suggestedTags.length === 0)"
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

        <StatusPanel
          v-if="status === 'appointment-failed'"
          class="feedback"
          tone="error"
          title="动态已发布，报名设置未完成"
          :message="appointmentError"
        />

        <text v-if="submitHint" class="field-error">{{ submitHint }}</text>

        <button
          v-if="status !== 'success' && status !== 'appointment-failed'"
          class="primary-button"
          :disabled="submitting"
          @tap="submit"
        >
          {{ submitting ? '正在发布…' : status === 'error' ? '重新发布' : '发布动态' }}
        </button>

        <view v-if="status === 'appointment-failed'" class="success-actions">
          <button class="primary-button" :disabled="retryingAppointment" @tap="retryAppointment">
            {{ retryingAppointment ? '正在创建预约…' : '重试创建预约' }}
          </button>
          <button class="secondary-button" @tap="openMyPosts">去我的动态</button>
        </view>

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
import AppHeader from '@/components/AppHeader.vue'
import { computed, ref, watch } from 'vue'
import { onShow } from '@dcloudio/uni-app'
import StatusPanel from '@/components/StatusPanel.vue'
import { getPostApi } from '@/api/runtime'
import { uploadMedia } from '@/api/media'
import { createAppointment } from '@/api/appointments'
import { suggestPostText } from '@/api/search'
import { captionNotice } from '@/utils/captionSuggestion'
import { describeError } from '@/api/errors'
import { authStore } from '@/stores/auth'
import { redirectToLogin } from '@/utils/navigate'
import { countCodePoints, POST_TEXT_MAX_LENGTH, validateEditedText } from '@/utils/postRules'
import { chosenMediaFormatError, POST_IMAGE_MAX_MB, type ChosenMediaInfo as ChosenMedia } from '@/utils/mediaRules'
import { choosePostMedia } from '@/utils/choosePostMedia'
import { toastError } from '@/utils/feedback'
import type { AppointmentKind, PostKind, PostSuggestionResult } from '@/api/types'

// 发布是底部 tab 页：未登录先引导登录，登录后回到本页。
onShow(() => {
  if (!authStore.isLoggedIn) {
    redirectToLogin()
  }
})

type RequestStatus = 'idle' | 'submitting' | 'success' | 'error' | 'appointment-failed'
type MediaKind = 'image' | 'video'
type UploadStatus = 'uploading' | 'done' | 'failed'

interface MediaDraft {
  localId: string
  fileName?: string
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

const MAX_IMAGES = 9
const MAX_IMAGE_BYTES = POST_IMAGE_MAX_MB * 1024 * 1024
const MAX_VIDEO_BYTES = 50 * 1024 * 1024
const MAX_VIDEO_COUNT = 1
const MAX_TAGS = 5
const PRESET_TAGS = ['校园', '美食', '学习', '运动', '生活']
const KIND_OPTIONS: Array<{ label: string; value: PostKind }> = [
  { label: '日常', value: 'NORMAL' },
  { label: '求助', value: 'HELP' },
  { label: '缺人', value: 'HELP_WANTED' },
  { label: '失物', value: 'LOST_FOUND' },
]

/** 以北京时间（UTC+8）取“当前”日期时间，供预约默认值使用。 */
function beijingParts(offsetMs = 0): { date: string; time: string } {
  const shifted = new Date(Date.now() + offsetMs + 8 * 3600 * 1000)
  const year = shifted.getUTCFullYear()
  const month = String(shifted.getUTCMonth() + 1).padStart(2, '0')
  const day = String(shifted.getUTCDate()).padStart(2, '0')
  const hour = String(shifted.getUTCHours()).padStart(2, '0')
  const minute = String(shifted.getUTCMinutes()).padStart(2, '0')
  return { date: `${year}-${month}-${day}`, time: `${hour}:${minute}` }
}

function toBeijingIso(date: string, time: string): string {
  return `${date}T${time}:00+08:00`
}

const text = ref('')
const tags = ref<string[]>([])
const tagDraft = ref('')
const tagError = ref('')
const mediaItems = ref<MediaDraft[]>([])
const compressVideo = ref(false)
const presetTags = PRESET_TAGS

const kind = ref<PostKind>('NORMAL')
const publishDefault = beijingParts()
const deadlineDefault = beijingParts(24 * 3600 * 1000)
const publishDate = ref(publishDefault.date)
const publishTime = ref(publishDefault.time)
const deadlineDate = ref(deadlineDefault.date)
const deadlineTime = ref(deadlineDefault.time)
const capacity = ref('1')
const allowedAccountsText = ref('')
const conditionNote = ref('')
const appointmentError = ref('')
const retryingAppointment = ref(false)

const status = ref<RequestStatus>('idle')
const submitting = ref(false)
let lastPublishAttempt: { payload: string; id: string } | undefined
const createdPostId = ref<number | null>(null)
const apiErrorMessage = ref('')
const submitHint = ref('')
const uploadBlock = computed(() => {
  if (mediaItems.value.some(item => item.status === 'uploading')) {
    return '媒体正在上传，请稍候再发布'
  }
  return mediaItems.value.some(item => item.status === 'failed')
    ? '有媒体上传失败，请点击重试或删除后再发布'
    : ''
})

// 仅更新因提交被拦截而显示的上传提示，保留正文和预约错误。
watch(uploadBlock, (current, previous) => {
  if (previous && submitHint.value === previous) submitHint.value = current
})

const suggestion = ref<PostSuggestionResult | null>(null)
const suggestionNotice = computed(() => suggestion.value ? captionNotice(suggestion.value, text.value) : '')
const writingStyles = [
  { value: 'NATURAL', label: '自然日常' },
  { value: 'LITERARY', label: '清新文艺' },
  { value: 'MELANCHOLY', label: '含蓄伤感' },
  { value: 'SUNNY', label: '阳光积极' },
  { value: 'CHUNIBYO', label: '中二热血' },
]
const writingStyleIndex = ref(0)
const suggestLoading = ref(false)
const textOnly = ref(false)
const canRetryText = ref(false)
const suggestError = ref('')

let sequence = 0
const pendingQueue: string[] = []
const MAX_PARALLEL_UPLOADS = 2
let activeUploads = 0

const textLength = computed(() => countCodePoints(text.value))
const canAddMedia = computed(
  () => !mediaItems.value.some((item) => item.kind === 'video') && mediaItems.value.length < MAX_IMAGES,
)
const needsAppointment = computed(
  () => kind.value === 'HELP_WANTED' || kind.value === 'LOST_FOUND',
)
const kindHint = computed(() => {
  switch (kind.value) {
    case 'HELP':
      return '求助发布后可在详情页标记已解决；已解决不可重新打开。'
    case 'HELP_WANTED':
      return '缺人招募会生成报名预约：待审核不占名额，审核通过后才占名额。'
    case 'LOST_FOUND':
      return '失物招领由你手动标记已找回或关闭，不按截止时间自动结束。'
    default:
      return '日常动态按普通内容展示，可在广场与搜索中被发现。'
  }
})

function selectKind(next: PostKind): void {
  if (kind.value === next) return
  kind.value = next
  appointmentError.value = ''
  submitHint.value = ''
}

function readPickerValue(event: Event): string {
  const detail = (event as unknown as { detail?: { value?: string } }).detail
  return typeof detail?.value === 'string' ? detail.value : ''
}

function onPublishDate(event: Event): void {
  const value = readPickerValue(event)
  if (value) publishDate.value = value
}

function onPublishTime(event: Event): void {
  const value = readPickerValue(event)
  if (value) publishTime.value = value
}

function onDeadlineDate(event: Event): void {
  const value = readPickerValue(event)
  if (value) deadlineDate.value = value
}

function onDeadlineTime(event: Event): void {
  const value = readPickerValue(event)
  if (value) deadlineTime.value = value
}

function parsedAllowedAccounts(): string[] {
  const seen = new Set<string>()
  const result: string[] = []
  for (const raw of allowedAccountsText.value.split(/[,，\s]+/)) {
    const account = raw.trim().toLowerCase()
    if (account && !seen.has(account)) {
      seen.add(account)
      result.push(account)
    }
  }
  return result
}

/** 发布请求前先在本地校验预约字段，避免动态已建但预约失败。 */
function validateAppointment(): string {
  if (!needsAppointment.value) return ''
  const start = Date.parse(toBeijingIso(publishDate.value, publishTime.value))
  const end = Date.parse(toBeijingIso(deadlineDate.value, deadlineTime.value))
  if (!Number.isFinite(start) || !Number.isFinite(end)) return '请选择有效的公开时间和截止时间'
  if (end <= start) return '截止时间必须晚于公开时间'
  if (kind.value === 'HELP_WANTED') {
    const value = Number(capacity.value)
    if (!Number.isInteger(value) || value < 1) return '人数上限须为大于 0 的整数'
    if (value > 10000) return '人数上限不能超过 10000'
    const accounts = parsedAllowedAccounts()
    if (accounts.length > 200) return '允许账号最多 200 项'
    if (accounts.some((account) => account.length > 32)) return '每个允许账号最多 32 个字符'
    if (countCodePoints(conditionNote.value.trim()) > 500) return '条件说明最多 500 个字符'
  }
  return ''
}

function appointmentPayload(postId: number): {
  postId: number
  kind: AppointmentKind
  publishAt: string
  deadline: string
  capacity: number
  allowedAccounts?: string[]
  allowedUserIds?: number[]
  conditionNote?: string
} {
  const isWanted = kind.value === 'HELP_WANTED'
  const note = conditionNote.value.trim()
  return {
    postId,
    kind: (isWanted ? 'HELP_WANTED' : 'LOST_FOUND') as AppointmentKind,
    publishAt: toBeijingIso(publishDate.value, publishTime.value),
    deadline: toBeijingIso(deadlineDate.value, deadlineTime.value),
    capacity: isWanted ? Number(capacity.value) : 1,
    ...(isWanted ? { allowedAccounts: parsedAllowedAccounts(), conditionNote: note || undefined } : {}),
  }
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
  // 临时路径（H5 blob:、部分微信临时路径）可能没有扩展名，不能按路径扩展名误判；
  // 优先用 MIME/原始文件名判断，无法判断时交给后端按文件内容校验。
  const formatError = chosenMediaFormatError(item)
  if (formatError) return toastAndStop(formatError)
  if (item.kind === 'image') {
    if (item.size > MAX_IMAGE_BYTES) return toastAndStop('单张图片不能超过 30 MB')
    return true
  }
  if (item.size > MAX_VIDEO_BYTES) return toastAndStop('单个视频不能超过 50MB')
  return true
}

function pushMedia(chosen: ChosenMedia): void {
  const draft: MediaDraft = {
    localId: `media_${Date.now()}_${sequence++}`,
    fileName: chosen.name,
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
    item.url = result.url
    item.status = 'done'
    item.progress = 100
  } catch (error) {
    item.status = 'failed'
    item.error = describeError(error)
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
  item.error = ''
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

const suggestBlock = computed(() => {
  if (mediaItems.value.some(item => item.status === 'uploading')) return '请等素材上传完成后再获取建议'
  if (mediaItems.value.some(item => item.status !== 'done' || !item.mediaId)) return '请重试或移除上传失败的素材'
  return text.value.trim() || mediaItems.value.length ? '' : '请填写想法或添加图片、视频'
})

let draftRevision = 0
let adopting = false
watch(() => [text.value, tags.value.slice(), writingStyleIndex.value,
  mediaItems.value.map(item => [item.tempPath, item.status, item.mediaId])], () => {
  draftRevision++
  suggestError.value = ''
  if (!adopting) {
    suggestion.value = null
    canRetryText.value = false
  }
}, { flush: 'sync' })

async function requestSuggestions(mode: 'draft' | 'text'): Promise<void> {
  if (suggestLoading.value || (mode === 'text' && !canRetryText.value)) return
  if (suggestBlock.value) {
    suggestError.value = suggestBlock.value
    return
  }
  textOnly.value = mode === 'text'
  const withMediaAndText = !textOnly.value && mediaItems.value.length > 0 && !!text.value.trim()
  canRetryText.value = false
  suggestLoading.value = true
  suggestError.value = ''
  suggestion.value = null
  const draftSnapshot = draftRevision
  try {
    const result = await suggestPostText(text.value, tags.value, Math.max(1, MAX_TAGS - tags.value.length), writingStyles[writingStyleIndex.value].value,
      textOnly.value ? [] : mediaItems.value.map(item => item.mediaId!))
    if (draftSnapshot !== draftRevision) {
      suggestError.value = '内容或风格已修改，请重新获取建议'
      return
    }
    suggestion.value = result
    canRetryText.value = withMediaAndText && result.engineMode === 'FALLBACK_KEYWORD'
      && !/额度|未配置|已关闭/.test(result.fallbackReason ?? '')
  } catch (error) {
    if (draftSnapshot !== draftRevision) return
    const status = (error as { status?: number })?.status
    canRetryText.value = withMediaAndText && (status === 0 || status === 408 || (status ?? 0) >= 500)
    suggestError.value = text.value.trim() ? '暂时无法生成建议，请稍后重试' : '请补充文字想法或重新选择素材后再试'
    suggestion.value = null
  } finally {
    suggestLoading.value = false
  }
}

function adoptText(): void {
  const suggested = suggestion.value?.suggestedText
  if (!suggested) return
  adopting = true
  text.value = suggested
  adopting = false
  suggestion.value = suggestion.value ? { ...suggestion.value, suggestedText: '' } : null
}

function adoptTag(tag: string): void {
  adopting = true
  addTag(tag)
  adopting = false
}

function dismissSuggestion(): void {
  suggestion.value = null
}

async function submit(): Promise<void> {
  if (submitting.value) return
  submitHint.value = ''

  if (uploadBlock.value) {
    submitHint.value = uploadBlock.value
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
  const appointmentProblem = validateAppointment()
  if (appointmentProblem) {
    submitHint.value = appointmentProblem
    return
  }

  status.value = 'submitting'
  submitting.value = true
  apiErrorMessage.value = ''
  appointmentError.value = ''
  try {
    const draft = {
      text: validation.normalized,
      mediaIds,
      tags: tags.value,
      kind: kind.value,
    }
    const payload = JSON.stringify(draft)
    if (lastPublishAttempt?.payload !== payload) {
      lastPublishAttempt = {
        payload,
        id: `${Date.now().toString(36)}-${Math.random().toString(36).slice(2)}-${Math.random().toString(36).slice(2)}`,
      }
    }
    const created = await getPostApi().create({ ...draft, clientRequestId: lastPublishAttempt.id })
    createdPostId.value = created.id
    if (needsAppointment.value) {
      try {
        await createAppointment(appointmentPayload(created.id))
      } catch (error) {
        // 动态已创建，只差预约设置；保留表单并允许单独重试，避免重复发帖。
        appointmentError.value = describeError(error)
        status.value = 'appointment-failed'
        return
      }
    }
    finalizeSuccess()
  } catch (error) {
    apiErrorMessage.value = describeError(error)
    status.value = 'error'
  } finally {
    submitting.value = false
  }
}

function finalizeSuccess(): void {
  lastPublishAttempt = undefined
  status.value = 'success'
  text.value = ''
  tags.value = []
  tagDraft.value = ''
  mediaItems.value = []
  pendingQueue.length = 0
  suggestion.value = null
  submitHint.value = ''
  appointmentError.value = ''
  kind.value = 'NORMAL'
  capacity.value = '1'
  allowedAccountsText.value = ''
  conditionNote.value = ''
}

async function retryAppointment(): Promise<void> {
  if (!createdPostId.value || retryingAppointment.value) return
  const problem = validateAppointment()
  if (problem) {
    appointmentError.value = problem
    return
  }
  retryingAppointment.value = true
  appointmentError.value = ''
  try {
    await createAppointment(appointmentPayload(createdPostId.value))
    finalizeSuccess()
  } catch (error) {
    appointmentError.value = describeError(error)
  } finally {
    retryingAppointment.value = false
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
  padding: 32rpx 32rpx calc(72rpx + env(safe-area-inset-bottom));
  background: var(--page-background);
}

.page-content {
  display: flex;
  flex-direction: column;
  gap: 24rpx;
  margin-top: 8rpx;
}

.card {
  padding: 34rpx;
  border: 1rpx solid #e8efee;
  border-radius: 28rpx;
  background: #ffffff;
  box-shadow: 0 18rpx 60rpx rgba(27, 71, 71, 0.08);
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
  color: #15373a;
  font-size: 32rpx;
  font-weight: 800;
}

.section-heading__hint {
  margin-top: 8rpx;
  color: #536e70;
  font-size: 23rpx;
  line-height: 1.5;
}

.counter {
  flex: 0 0 auto;
  color: #536e70;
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

.kind-section {
  margin-top: 28rpx;
  padding-top: 24rpx;
  border-top: 1rpx solid #e8efee;
}

.kind-row {
  display: flex;
  flex-wrap: wrap;
  gap: 12rpx;
  margin-top: 14rpx;
}

.kind-chip {
  padding: 10rpx 28rpx;
  border-radius: 999rpx;
  background: #f1f5f4;
  color: #536e70;
  font-size: 24rpx;
}

.kind-chip--active {
  background: var(--brand-gradient);
  color: #ffffff;
  font-weight: 600;
}

.kind-hint {
  display: block;
  margin-top: 10rpx;
  font-size: 21rpx;
  color: #7a9091;
  line-height: 1.5;
}

.appointment-section {
  margin-top: 22rpx;
  padding: 20rpx;
  border: 1rpx solid #e8efee;
  border-radius: 16rpx;
  background: #f7faf9;
}

.appointment-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 12rpx;
}

.appointment-hint {
  font-size: 20rpx;
  color: var(--primary);
}

.field-row {
  display: flex;
  align-items: center;
  gap: 16rpx;
  margin-top: 16rpx;
}

.field-row--column {
  flex-direction: column;
  align-items: stretch;
  gap: 8rpx;
}

.field-label {
  flex: 0 0 auto;
  width: 190rpx;
  font-size: 23rpx;
  color: #536e70;
}

.field-row--column .field-label {
  width: auto;
}

.picker-group {
  display: flex;
  flex: 1;
  gap: 10rpx;
  min-width: 0;
}

.picker {
  padding: 10rpx 18rpx;
  border: 1rpx solid #e8efee;
  border-radius: 12rpx;
  background: #ffffff;
  font-size: 23rpx;
  color: #15373a;
}

.field-input {
  flex: 1;
  height: 68rpx;
  padding: 0 18rpx;
  border: 1rpx solid #e8efee;
  border-radius: 12rpx;
  background: #ffffff;
  font-size: 24rpx;
  color: #15373a;
  box-sizing: border-box;
}

.field-input--number {
  max-width: 200rpx;
}

.field-textarea {
  box-sizing: border-box;
  width: 100%;
  min-height: 140rpx;
  padding: 16rpx 18rpx;
  border: 1rpx solid #e8efee;
  border-radius: 12rpx;
  background: #ffffff;
  font-size: 24rpx;
  line-height: 1.6;
  color: #15373a;
}

.media-section,
.tag-section,
.suggest-section {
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

.tag-preset-row {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10rpx;
  margin-top: 14rpx;
}

.tag-preset-label {
  font-size: 21rpx;
  color: #7a9091;
}

.tag-preset {
  padding: 4rpx 16rpx;
  border-radius: 999rpx;
  background: #f1f5f4;
  color: #536e70;
  font-size: 22rpx;
}

.tag-preset--disabled {
  opacity: 0.45;
}

.tag-preset--suggest {
  background: #eef5f4;
  color: #147b75;
}

.suggest-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.suggest-btn {
  padding: 8rpx 24rpx;
  border-radius: 999rpx;
  background: var(--brand-gradient);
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
  color: #7a9091;
  line-height: 1.5;
}

.suggest-panel {
  margin-top: 16rpx;
  padding: 20rpx;
  border-radius: 16rpx;
  background: #f7faf9;
  border: 1rpx solid #e8efee;
}

.suggest-source {
  display: block;
  margin-bottom: 10rpx;
  color: var(--primary);
  font-size: 22rpx;
}

.suggest-retry__button {
  margin: 14rpx 0 0;
  width: fit-content;
  padding: 0 24rpx;
  border-radius: 999rpx;
  font-size: 25rpx;
  line-height: 68rpx;
  color: var(--primary);
  background: #e3f2ec;
}

.suggest-retry + .suggest-block,
.suggest-block + .suggest-block {
  margin-top: 16rpx;
}

.suggest-block__label {
  display: block;
  font-size: 21rpx;
  color: #7a9091;
}

.suggest-block__content {
  display: block;
  margin-top: 6rpx;
  font-size: 26rpx;
  line-height: 1.6;
  color: #15373a;
}

.suggest-block__actions {
  display: flex;
  gap: 24rpx;
  margin-top: 10rpx;
}

.mini-link {
  font-size: 23rpx;
  color: var(--primary);
  font-weight: 600;
}

.mini-link--muted {
  color: #7a9091;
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
  color: #7a9091;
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
  background: var(--brand-gradient);
  box-shadow: 0 12rpx 28rpx rgba(17, 84, 80, 0.15);
}

.primary-button[disabled] {
  opacity: 0.58;
  box-shadow: none;
}

.secondary-button {
  color: #15373a;
  background: var(--primary-soft);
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
  color: #536e70;
  background: transparent;
  font-size: 24rpx;
}
</style>
