<template>
  <view class="comment-input">
    <textarea
      class="comment-input__area"
      :value="modelValue"
      :maxlength="-1"
      :disabled="submitting"
      placeholder="说点什么…（1–500 字）"
      @input="onInput"
    />
    <view class="comment-input__foot">
      <text class="comment-input__count" :class="{ 'comment-input__count--over': overLimit }">
        {{ chars }}/{{ COMMENT_MAX_LENGTH }}
      </text>
      <button
        class="comment-input__submit"
        size="mini"
        :disabled="!canSubmit"
        :loading="submitting"
        @tap="submit"
      >
        {{ submitting ? '提交中…' : '发表评论' }}
      </button>
    </view>
    <text v-if="localError" class="comment-input__error">{{ localError }}</text>
    <text v-if="error" class="comment-input__error">{{ error }}</text>
  </view>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { COMMENT_MAX_LENGTH, countCommentChars, validateComment } from '@/utils/interaction.ts'

const props = withDefaults(
  defineProps<{
    modelValue: string
    submitting?: boolean
    /** 父组件提交失败后的提示；失败时不清空输入。 */
    error?: string
  }>(),
  { submitting: false, error: '' },
)

const emit = defineEmits<{
  (event: 'update:modelValue', value: string): void
  (event: 'submit', value: string): void
}>()

const localError = ref('')
const chars = computed(() => countCommentChars(props.modelValue))
const overLimit = computed(() => chars.value > COMMENT_MAX_LENGTH)
const canSubmit = computed(
  () => !props.submitting && !overLimit.value && props.modelValue.trim().length > 0,
)

watch(
  () => props.modelValue,
  () => {
    localError.value = ''
  },
)

/** uni textarea 的事件在 H5/小程序两端类型不同，这里统一取 detail.value。 */
function onInput(event: unknown): void {
  const detail = (event as { detail?: { value?: string } })?.detail
  emit('update:modelValue', typeof detail?.value === 'string' ? detail.value : '')
}

function submit(): void {
  const result = validateComment(props.modelValue)
  if (!result.ok) {
    localError.value = result.message
    return
  }
  localError.value = ''
  emit('submit', result.value)
}
</script>

<style scoped>
.comment-input {
  margin-top: 20rpx;
  padding: 20rpx;
  border-radius: 16rpx;
  background-color: #fafbfd;
}

.comment-input__area {
  width: 100%;
  height: 150rpx;
  font-size: 26rpx;
  line-height: 1.6;
  color: #2b3242;
}

.comment-input__foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-top: 8rpx;
}

.comment-input__count {
  font-size: 22rpx;
  color: #a0a7b6;
}

.comment-input__count--over {
  color: #e5484d;
}

.comment-input__submit {
  padding: 0 32rpx;
  height: 60rpx;
  line-height: 60rpx;
  font-size: 24rpx;
  color: #ffffff;
  background-color: #3a6ff2;
  border-radius: 30rpx;
}

.comment-input__submit::after {
  border: none;
}

.comment-input__error {
  display: block;
  margin-top: 8rpx;
  font-size: 22rpx;
  color: #e5484d;
}
</style>
