<template>
  <view class="rate">
    <view class="rate__head">
      <text class="rate__label">我的评分</text>
      <text v-if="modelValue" class="rate__value">{{ modelValue }} 星</text>
      <text v-else class="rate__value rate__value--empty">请选择 1–5 星</text>
    </view>
    <view class="rate__stars">
      <text
        v-for="n in 5"
        :key="n"
        class="rate__star"
        :class="{ 'rate__star--on': n <= (modelValue || 0) }"
        @tap="select(n)"
      >
        ★
      </text>
    </view>
    <button
      class="rate__submit"
      size="mini"
      :disabled="!modelValue || submitting || disabled"
      :loading="submitting"
      @tap="submit"
    >
      {{ submitting ? '提交中…' : '提交评分' }}
    </button>
    <text v-if="disabled" class="rate__disabled">{{ disabledText }}</text>
  </view>
</template>

<script setup lang="ts">
const props = withDefaults(
  defineProps<{
    modelValue: number | null
    submitting?: boolean
    disabled?: boolean
    disabledText?: string
  }>(),
  { submitting: false, disabled: false, disabledText: '' },
)

const emit = defineEmits<{
  (event: 'update:modelValue', score: number): void
  (event: 'submit', score: number): void
}>()

function select(score: number): void {
  emit('update:modelValue', score)
}

function submit(): void {
  if (!props.modelValue) return
  emit('submit', props.modelValue)
}
</script>

<style scoped>
.rate {
  margin-top: 18rpx;
}

.rate__head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
}

.rate__label {
  font-size: 26rpx;
  font-weight: 600;
  color: #23293a;
}

.rate__value {
  font-size: 24rpx;
  color: #f5a623;
}

.rate__value--empty {
  color: #a0a7b6;
}

.rate__stars {
  display: flex;
  gap: 12rpx;
  margin-top: 8rpx;
}

.rate__star {
  font-size: 52rpx;
  line-height: 1.2;
  color: #d8dce4;
}

.rate__star--on {
  color: #f5a623;
}

.rate__submit {
  margin-top: 14rpx;
  padding: 0 36rpx;
  height: 64rpx;
  line-height: 64rpx;
  font-size: 24rpx;
  color: #ffffff;
  background-color: #3a6ff2;
  border-radius: 32rpx;
}

.rate__submit::after {
  border: none;
}

.rate__disabled {
  display: block;
  margin-top: 8rpx;
  font-size: 22rpx;
  color: #a0a7b6;
}
</style>
