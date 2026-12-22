<template>
  <view v-if="visible" class="overlay">
    <view class="overlay__mask" @tap="close" @touchmove.stop.prevent />
    <view class="sheet" :class="{ 'sheet--rating': mode === 'rating' }" @tap.stop>
      <!-- 评论：底部输入框，自动聚焦并让位给键盘 -->
      <template v-if="mode === 'comment'">
        <view class="sheet__head">
          <text class="sheet__title">发表评论</text>
          <text class="sheet__counter" :class="{ 'sheet__counter--danger': length > 500 }">{{ length }}/500</text>
        </view>
        <textarea
          v-model="draft"
          class="sheet__input"
          :maxlength="500"
          :focus="focus"
          :adjust-position="true"
          :cursor-spacing="140"
          :disabled="submitting"
          placeholder="说点什么…"
          placeholder-class="sheet__placeholder"
          @input="onDraftInput"
        />

        <!-- 评论图片：最多 3 张，上传进度、失败重试、删除与预览 -->
        <view class="sheet__images">
          <view v-for="image in commentImages" :key="image.localId" class="sheet__image">
            <image
              class="sheet__image-src"
              :src="image.path"
              mode="aspectFill"
              @tap.stop="previewLocalImage(image.path)"
            />
            <view v-if="image.status === 'uploading'" class="sheet__image-mask">
              {{ image.progress }}%
            </view>
            <view
              v-else-if="image.status === 'failed'"
              class="sheet__image-mask sheet__image-mask--error"
              @tap.stop="retryImage(image)"
            >
              重试
            </view>
            <view
              v-if="!submitting"
              class="sheet__image-remove"
              @tap.stop="removeImage(image)"
            >
              ×
            </view>
          </view>
          <view
            v-if="commentImages.length < MAX_COMMENT_IMAGES"
            class="sheet__image sheet__image--add"
            @tap.stop="chooseImages"
          >
            <text class="sheet__image-add">＋</text>
            <text class="sheet__image-add-text">图片</text>
          </view>
        </view>
        <text class="sheet__image-hint">可添加最多 3 张图片，支持 JPG、PNG、WebP</text>

        <text v-if="error" class="sheet__error">{{ error }}</text>
        <view class="sheet__actions">
          <view class="sheet-btn sheet-btn--ghost" @tap.stop="close">取消</view>
          <view
            class="sheet-btn sheet-btn--primary"
            :class="{ 'sheet-btn--disabled': submitting || !canSendComment }"
            @tap.stop="submitComment"
          >
            {{ submitting ? '发送中…' : '发送' }}
          </view>
        </view>
      </template>

      <!-- 评分：1–5 整数滑动条，只有点“确认评分”才提交 -->
      <template v-else>
        <view class="sheet__head">
          <text class="sheet__title">{{ hasRating ? '修改评分' : '给这条动态评分' }}</text>
          <text class="sheet__score">{{ score }} 分</text>
        </view>
        <view class="rating">
          <view class="sheet__scale">
            <view v-for="n in 5" :key="n" class="rating__step" :class="{ 'rating__step--selected': n === score }"
              role="button" :aria-label="n + ' 分'" :aria-pressed="n === score" @tap="selectScore(n)">
              <image class="rating__star" :src="n <= score ? '/static/campus/rated.png' : '/static/campus/star.png'" />
              <text>{{ n }}</text>
            </view>
          </view>
          <slider
            class="sheet__slider"
            :min="1"
            :max="5"
            :step="1"
            :value="score"
            :disabled="submitting"
            active-color="#eb6844"
            background-color="#dce8e6"
            block-color="#15373a"
            :block-size="22"
            @changing="onSliding"
            @change="onSliding"
          />
        </view>
        <text class="sheet__hint">轻点星星或拖动滑块，确认后才会提交</text>
        <text v-if="error" class="sheet__error">{{ error }}</text>
        <view class="sheet__actions">
          <view class="sheet-btn sheet-btn--ghost" @tap.stop="close">取消</view>
          <view
            class="sheet-btn sheet-btn--primary"
            :class="{ 'sheet-btn--disabled': submitting }"
            @tap.stop="submitRating"
          >
            {{ submitting ? '提交中…' : '确认评分' }}
          </view>
        </view>
      </template>
    </view>
  </view>
</template>

<script setup lang="ts">
import { computed, nextTick, reactive, ref, watch } from 'vue'
import { addPostComment, ratePost } from '@/api/interaction.ts'
import { describeError } from '@/api/errors.ts'
import { uploadMedia } from '@/api/media.ts'
import type { Comment, PostRatingResult } from '@/api/types.ts'
import { chosenMediaFormatError, POST_IMAGE_MAX_MB } from '@/utils/mediaRules.ts'

const props = withDefaults(
  defineProps<{
    visible: boolean
    mode: 'comment' | 'rating'
    postId: number
    /** 已有评分时预选原值；无评分默认 3 分但不提交。 */
    initialRating?: number | null
  }>(),
  { initialRating: null },
)

const emit = defineEmits<{
  (e: 'update:visible', value: boolean): void
  (e: 'comment-created', comment: Comment): void
  (e: 'rating-updated', result: PostRatingResult): void
}>()

const draft = ref('')
const score = ref(3)
const focus = ref(false)
const submitting = ref(false)
const error = ref('')

/* 评论图片草稿：最多 3 张，上传完成才拿 mediaId 绑定到评论。 */
type CommentImageStatus = 'uploading' | 'done' | 'failed'

interface CommentImageDraft {
  localId: string
  path: string
  status: CommentImageStatus
  progress: number
  mediaId?: number
  error?: string
}

const MAX_COMMENT_IMAGES = 3
const MAX_COMMENT_IMAGE_BYTES = POST_IMAGE_MAX_MB * 1024 * 1024
const commentImages = ref<CommentImageDraft[]>([])
let imageSequence = 0
/** 同一评论请求重试时复用，修改正文/图片后失效；服务端以此保证不重复创建。 */
let commentRequestId = ''
/** 记住当前草稿所属动态：切到另一条动态时清空，避免把 A 帖草稿发到 B 帖。 */
let draftPostId = 0

const length = computed(() => Array.from(draft.value).length)
const hasRating = computed(() => props.initialRating !== null && props.initialRating !== undefined)
const uploadingImages = computed(() => commentImages.value.some((item) => item.status === 'uploading'))
const failedImages = computed(() => commentImages.value.some((item) => item.status === 'failed'))
const canSendComment = computed(
  () =>
    !uploadingImages.value &&
    !failedImages.value &&
    (length.value > 0 ||
      commentImages.value.some((item) => item.status === 'done' && typeof item.mediaId === 'number')),
)

function resetFor(mode: 'comment' | 'rating'): void {
  error.value = ''
  submitting.value = false
  if (mode === 'rating') {
    score.value = hasRating.value ? Math.min(5, Math.max(1, Math.round(props.initialRating as number))) : 3
    focus.value = false
  }
}

watch(
  () => [props.visible, props.mode, props.postId] as const,
  ([visible]) => {
    if (!visible) {
      focus.value = false
      return
    }
    if (props.mode === 'comment' && draftPostId !== props.postId) {
      resetCommentDraft()
      draftPostId = props.postId
    }
    resetFor(props.mode)
    if (props.mode === 'comment') {
      // 先让弹层渲染出来，再触发聚焦，微信端才能拉起键盘。
      nextTick(() => {
        setTimeout(() => {
          focus.value = true
        }, 80)
      })
    }
  },
  { immediate: true },
)

function close(): void {
  if (submitting.value) return
  focus.value = false
  emit('update:visible', false)
}

function onDraftInput(): void {
  commentRequestId = ''
  if (error.value) error.value = ''
}

function newRequestId(): string {
  // 1–64 位字母数字或 ._-，且不同评论请求之间不重复。
  return `comment-${Date.now().toString(36)}-${(imageSequence++).toString(36)}`
}

function chooseImages(): void {
  if (submitting.value) return
  error.value = ''
  const remaining = MAX_COMMENT_IMAGES - commentImages.value.length
  if (remaining <= 0) {
    error.value = '最多选择三张图片'
    return
  }
  uni.chooseImage({
    count: remaining,
    sizeType: ['original', 'compressed'],
    sourceType: ['album', 'camera'],
    success: (res) => {
      const rawFiles: unknown = res.tempFiles
      const fileList = Array.isArray(rawFiles) ? rawFiles : rawFiles ? [rawFiles] : []
      for (let index = 0; index < res.tempFilePaths.length; index += 1) {
        const path = res.tempFilePaths[index]
        if (!path) continue
        const file = fileList[index] as
          | { size?: number; name?: string; type?: string }
          | undefined
        const size = Number(file?.size ?? 0)
        if (size > MAX_COMMENT_IMAGE_BYTES) {
          error.value = '单张图片不能超过 30 MB'
          continue
        }
        const formatError = chosenMediaFormatError({
          path,
          kind: 'image',
          name: typeof file?.name === 'string' ? file.name : undefined,
          mime: typeof file?.type === 'string' ? file.type : undefined,
        })
        if (formatError) {
          error.value = formatError
          continue
        }
        const draftImage = reactive<CommentImageDraft>({
          localId: `image_${Date.now()}_${imageSequence++}`,
          path,
          status: 'uploading',
          progress: 0,
        })
        commentImages.value.push(draftImage)
        commentRequestId = ''
        void uploadImage(draftImage)
      }
    },
  })
}

async function uploadImage(item: CommentImageDraft): Promise<void> {
  try {
    const result = await uploadMedia(item.path, (percent) => {
      item.progress = percent
    })
    item.mediaId = result.mediaId
    item.status = 'done'
    item.progress = 100
    item.error = ''
  } catch (err) {
    item.status = 'failed'
    item.error = describeError(err)
    error.value = item.error
  }
}

function retryImage(item: CommentImageDraft): void {
  if (submitting.value || item.status !== 'failed') return
  item.status = 'uploading'
  item.progress = 0
  item.error = ''
  error.value = ''
  commentRequestId = ''
  void uploadImage(item)
}

function removeImage(item: CommentImageDraft): void {
  if (submitting.value) return
  commentImages.value = commentImages.value.filter((entry) => entry.localId !== item.localId)
  commentRequestId = ''
  error.value = ''
}

function previewLocalImage(path: string): void {
  if (!path) return
  uni.previewImage({ urls: [path], current: path })
}

function resetCommentDraft(): void {
  draft.value = ''
  commentImages.value = []
  commentRequestId = ''
  error.value = ''
}

function selectScore(value: number): void {
  if (submitting.value || !Number.isFinite(value)) return
  score.value = Math.min(5, Math.max(1, Math.round(value)))
  error.value = ''
}

function onSliding(event: { detail?: { value?: number } }): void {
  selectScore(Number(event.detail?.value ?? score.value))
}

async function submitComment(): Promise<void> {
  if (submitting.value) return
  if (uploadingImages.value) {
    error.value = '图片正在上传，请稍候'
    return
  }
  if (failedImages.value) {
    error.value = '有图片上传失败，请重试或删除'
    return
  }
  const content = draft.value.trim()
  const count = Array.from(content).length
  const imageIds = commentImages.value
    .filter((item) => item.status === 'done' && typeof item.mediaId === 'number')
    .map((item) => item.mediaId as number)
  if (count === 0 && imageIds.length === 0) {
    error.value = '请填写评论或选择图片'
    return
  }
  if (count > 500) {
    error.value = '评论最多 500 个字符'
    return
  }
  if (imageIds.length > MAX_COMMENT_IMAGES) {
    error.value = '最多选择三张图片'
    return
  }
  submitting.value = true
  error.value = ''
  if (!commentRequestId) commentRequestId = newRequestId()
  try {
    const created = await addPostComment(props.postId, content, {
      imageIds,
      clientRequestId: commentRequestId,
    })
    resetCommentDraft()
    focus.value = false
    emit('comment-created', created)
    emit('update:visible', false)
  } catch (err) {
    // 失败保留文字、图片与请求键；原样重试不会重复创建已成功但响应丢失的评论。
    error.value = describeError(err)
  } finally {
    submitting.value = false
  }
}

async function submitRating(): Promise<void> {
  if (submitting.value) return
  const value = Math.min(5, Math.max(1, Math.round(score.value)))
  submitting.value = true
  error.value = ''
  try {
    const result = await ratePost(props.postId, value)
    emit('rating-updated', result)
    emit('update:visible', false)
  } catch (err) {
    error.value = describeError(err)
  } finally {
    submitting.value = false
  }
}
</script>

<style scoped lang="scss">
@import '../styles/campus.scss';
.overlay {
  position: fixed;
  inset: 0;
  bottom: var(--window-bottom, 0px);
  z-index: 1000;
  display: flex;
  align-items: flex-end;
}

.overlay__mask {
  position: absolute;
  inset: 0;
  background: rgba(20, 24, 35, 0.45);
}

.sheet {
  position: relative;
  z-index: 1;
  box-sizing: border-box;
  width: 100%;
  max-width: 960rpx;
  margin: 0 auto;
  max-height: 88vh;
  overflow-y: auto;
  padding: 28rpx 32rpx calc(28rpx + env(safe-area-inset-bottom));
  border-radius: 28rpx 28rpx 0 0;
  background: #ffffff;
  box-shadow: 0 -8rpx 32rpx rgba(20, 24, 35, 0.16);
}

.sheet__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.sheet__title {
  font-size: 30rpx;
  font-weight: 600;
  color: #15373a;
}

.sheet__counter {
  font-size: 22rpx;
  color: #789091;
}

.sheet__counter--danger {
  color: var(--danger);
}

.sheet--rating {
  max-width: 530px;
  padding: 22px 20px calc(20px + env(safe-area-inset-bottom));
  border-radius: 24px 24px 0 0;
  .sheet__title { font-size: $heading; font-weight: 700; color: $ink; }
  .sheet__actions { margin-top: 20px; gap: 10px; }
  .sheet-btn { height: 46px; font-size: $body; border-radius: 24px; cursor: pointer; }
  .sheet-btn--primary { flex: 2; }
}
.sheet__score { font-size: 17px; font-weight: 750; color: $teal; background: $soft; padding: 3px 14px; border-radius: 22px; }

.sheet__input {
  box-sizing: border-box;
  width: 100%;
  min-height: 200rpx;
  margin-top: 20rpx;
  padding: 20rpx;
  border: 1rpx solid #e8efee;
  border-radius: 16rpx;
  background: #f7faf9;
  font-size: 28rpx;
  line-height: 1.6;
  color: #15373a;
}

.sheet__placeholder {
  color: #a5b7b7;
}

.sheet__images {
  display: flex;
  flex-wrap: wrap;
  gap: 12rpx;
  margin-top: 16rpx;
}

.sheet__image {
  position: relative;
  width: 148rpx;
  height: 148rpx;
  border-radius: 14rpx;
  overflow: hidden;
  background: #f1f5f4;
  border: 1rpx solid #e8efee;
  box-sizing: border-box;
}

.sheet__image-src {
  display: block;
  width: 100%;
  height: 100%;
}

.sheet__image-mask {
  position: absolute;
  inset: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  background: rgba(20, 24, 35, 0.45);
  color: #ffffff;
  font-size: 22rpx;
}

.sheet__image-mask--error {
  background: rgba(196, 50, 61, 0.72);
}

.sheet__image-remove {
  position: absolute;
  right: 0;
  top: 0;
  width: 40rpx;
  height: 40rpx;
  line-height: 36rpx;
  text-align: center;
  border-radius: 0 0 0 14rpx;
  background: rgba(20, 24, 35, 0.58);
  color: #ffffff;
  font-size: 28rpx;
}

.sheet__image--add {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  background: #f7faf9;
  border-style: dashed;
  color: #789091;
}

.sheet__image-add {
  font-size: 40rpx;
  line-height: 1;
}

.sheet__image-add-text {
  margin-top: 4rpx;
  font-size: 20rpx;
}

.sheet__image-hint {
  display: block;
  margin-top: 10rpx;
  font-size: 20rpx;
  color: #789091;
}

.rating { margin-top: 18px; padding: 16px 12px 12px; border-radius: $radius; background: linear-gradient(120deg, $soft, $paper); }
.sheet__scale { display: flex; justify-content: space-between; }
.rating__step { width: 44px; display: flex; flex-direction: column; align-items: center; gap: 4px; color: $muted; font-size: 13px; cursor: pointer; }
.rating__star { width: 25px; height: 25px; transition: transform .16s; }
.rating__step--selected { color: #bf4328; font-weight: 750; }
.rating__step--selected .rating__star { transform: scale(1.16); }
.sheet__slider { margin: 8px 22px 0; }
.sheet__hint { display: block; margin-top: 12px; font-size: $small; text-align: center; color: $muted; }

.sheet__error {
  display: block;
  margin-top: 12rpx;
  font-size: 23rpx;
  color: var(--danger);
}

.sheet__actions {
  display: flex;
  gap: 20rpx;
  margin-top: 24rpx;
}

.sheet-btn {
  flex: 1;
  display: flex;
  align-items: center;
  justify-content: center;
  height: 84rpx;
  border-radius: 16rpx;
  font-size: 28rpx;
  font-weight: 600;
}

.sheet-btn--ghost {
  background: $mist;
  color: $ink;
}

.sheet-btn--primary {
  background: $ink;
  color: #ffffff;
}

.sheet-btn--disabled {
  opacity: 0.55;
}
</style>
