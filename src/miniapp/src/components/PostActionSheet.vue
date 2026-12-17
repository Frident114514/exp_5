<template>
  <view v-if="visible" class="overlay">
    <view class="overlay__mask" @tap="close" @touchmove.stop.prevent />
    <view class="sheet" @tap.stop>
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
        <text v-if="error" class="sheet__error">{{ error }}</text>
        <view class="sheet__actions">
          <view class="sheet-btn sheet-btn--ghost" @tap.stop="close">取消</view>
          <view
            class="sheet-btn sheet-btn--primary"
            :class="{ 'sheet-btn--disabled': submitting || length === 0 }"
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
        <slider
          class="sheet__slider"
          :min="1"
          :max="5"
          :step="1"
          :value="score"
          active-color="#ff6b9d"
          background-color="#f0f2f6"
          block-size="24"
          @changing="onSliding"
          @change="onSliding"
        />
        <view class="sheet__scale">
          <text>1 分</text>
          <text>5 分</text>
        </view>
        <text class="sheet__hint">拖动滑块选择，确认后才会提交</text>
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
import { computed, nextTick, ref, watch } from 'vue'
import { addPostComment, ratePost } from '@/api/interaction.ts'
import { describeError } from '@/api/errors.ts'
import type { Comment, PostRatingResult } from '@/api/types.ts'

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

const length = computed(() => Array.from(draft.value).length)
const hasRating = computed(() => props.initialRating !== null && props.initialRating !== undefined)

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
  if (error.value) error.value = ''
}

function onSliding(event: { detail?: { value?: number } }): void {
  const value = Math.round(Number(event.detail?.value ?? score.value))
  if (Number.isFinite(value)) score.value = Math.min(5, Math.max(1, value))
}

async function submitComment(): Promise<void> {
  if (submitting.value) return
  const content = draft.value.trim()
  const count = Array.from(content).length
  if (count === 0) {
    error.value = '评论内容不能为空'
    return
  }
  if (count > 500) {
    error.value = '评论最多 500 个字符'
    return
  }
  submitting.value = true
  error.value = ''
  try {
    const created = await addPostComment(props.postId, content)
    draft.value = ''
    focus.value = false
    emit('comment-created', created)
    emit('update:visible', false)
  } catch (err) {
    // 失败保留草稿，用户可修改后重试。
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

<style scoped>
.overlay {
  position: fixed;
  inset: 0;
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
  color: #1d2129;
}

.sheet__counter {
  font-size: 22rpx;
  color: #86909c;
}

.sheet__counter--danger {
  color: #e5484d;
}

.sheet__score {
  font-size: 34rpx;
  font-weight: 700;
  color: #ff6b9d;
}

.sheet__input {
  box-sizing: border-box;
  width: 100%;
  min-height: 200rpx;
  margin-top: 20rpx;
  padding: 20rpx;
  border: 1rpx solid #e9edf4;
  border-radius: 16rpx;
  background: #fbfcff;
  font-size: 28rpx;
  line-height: 1.6;
  color: #1d2129;
}

.sheet__placeholder {
  color: #c0c4cc;
}

.sheet__slider {
  margin-top: 20rpx;
}

.sheet__scale {
  display: flex;
  justify-content: space-between;
  padding: 0 12rpx;
  font-size: 20rpx;
  color: #86909c;
}

.sheet__hint {
  display: block;
  margin-top: 10rpx;
  font-size: 22rpx;
  color: #86909c;
}

.sheet__error {
  display: block;
  margin-top: 12rpx;
  font-size: 23rpx;
  color: #e5484d;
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
  background: #f4f6fa;
  color: #4e5969;
}

.sheet-btn--primary {
  background: linear-gradient(135deg, #ff8fb8, #ff5c93);
  color: #ffffff;
}

.sheet-btn--disabled {
  opacity: 0.55;
}
</style>
