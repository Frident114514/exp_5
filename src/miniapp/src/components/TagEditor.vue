<script setup lang="ts">
/** 标签添加、删除与建议采用 · 维护人：M06 */
import { computed, ref } from 'vue'
import { addTag, MAX_TAGS, mergeSuggestedTags } from '@/utils/tags.ts'

const props = withDefaults(
  defineProps<{
    modelValue: string[]
    suggestions?: string[]
    disabled?: boolean
  }>(),
  { suggestions: () => [], disabled: false },
)

const emit = defineEmits<{
  'update:modelValue': [tags: string[]]
}>()

const input = ref('')
const error = ref('')

const availableSuggestions = computed(() => props.suggestions.filter((tag) => !props.modelValue.includes(tag)))

function addCurrent(): void {
  if (props.disabled) return
  const result = addTag(props.modelValue, input.value)
  error.value = result.error
  if (!result.error) {
    emit('update:modelValue', result.tags)
    input.value = ''
  }
}

function remove(tag: string): void {
  if (props.disabled) return
  error.value = ''
  emit('update:modelValue', props.modelValue.filter((item) => item !== tag))
}

function adopt(tag: string): void {
  if (props.disabled) return
  if (props.modelValue.length >= MAX_TAGS) {
    error.value = `最多添加 ${MAX_TAGS} 个标签`
    return
  }
  emit('update:modelValue', mergeSuggestedTags(props.modelValue, [tag]))
}

function adoptAll(): void {
  if (props.disabled) return
  const next = mergeSuggestedTags(props.modelValue, availableSuggestions.value)
  if (next.length >= MAX_TAGS && availableSuggestions.value.length > MAX_TAGS - props.modelValue.length) {
    error.value = `最多添加 ${MAX_TAGS} 个标签，已采用前 ${MAX_TAGS} 个`
  }
  emit('update:modelValue', next)
}
</script>

<template>
  <view class="tag-editor">
    <text class="section__title">标签</text>
    <text class="section__desc">最多 {{ MAX_TAGS }} 个；单个标签 1–20 个字符，重复标签会合并。</text>

    <view class="tag-editor__input-row">
      <input
        v-model="input"
        class="tag-editor__input"
        placeholder="输入标签后添加"
        placeholder-class="form-placeholder"
        :disabled="disabled || modelValue.length >= MAX_TAGS"
        :maxlength="-1"
        @confirm="addCurrent"
      />
      <button class="tag-editor__add" :disabled="disabled || modelValue.length >= MAX_TAGS" @tap="addCurrent">添加</button>
    </view>

    <text v-if="error" class="form-error">{{ error }}</text>

    <view v-if="modelValue.length" class="tag-editor__chips">
      <view v-for="tag in modelValue" :key="tag" class="tag-chip">
        <text>{{ tag }}</text>
        <text class="tag-chip__remove" @tap="remove(tag)">×</text>
      </view>
    </view>

    <view v-if="availableSuggestions.length" class="tag-editor__suggestions">
      <view class="tag-editor__suggestion-head">
        <text class="text-caption">推荐标签（确认后才会采用）</text>
        <text class="tag-editor__adopt-all" @tap="adoptAll">全部采用</text>
      </view>
      <view class="tag-editor__chips">
        <button v-for="tag in availableSuggestions" :key="tag" class="tag-suggestion" @tap="adopt(tag)">
          {{ tag }} +
        </button>
      </view>
    </view>
  </view>
</template>

<style lang="scss" scoped>
.tag-editor {
  display: flex;
  flex-direction: column;
  gap: $space-sm;

  &__input-row {
    display: flex;
    gap: $space-sm;
  }

  &__input {
    flex: 1;
    height: $control-height;
    padding: 0 $space-md;
    font-size: $font-size-body;
    color: $text-primary;
    border: 1px solid $border-color;
    border-radius: $control-radius;
    background: $bg-card;
  }

  &__add {
    @include button-reset;

    min-width: 132rpx;
    height: $control-height;
    color: $brand-primary;
    border-radius: $control-radius;
    background: $brand-primary-light;
    font-size: $font-size-body;
    font-weight: $font-weight-medium;
  }

  &__chips {
    display: flex;
    flex-wrap: wrap;
    gap: $space-xs;
  }

  &__suggestions {
    display: flex;
    flex-direction: column;
    gap: $space-xs;
    padding: $space-sm;
    border-radius: $radius-sm;
    background: $bg-muted;
  }

  &__suggestion-head {
    @include flex-between;
  }

  &__adopt-all {
    color: $brand-primary;
    font-size: $font-size-caption;
  }
}

.tag-chip,
.tag-suggestion {
  display: inline-flex;
  align-items: center;
  gap: 8rpx;
  padding: 8rpx 14rpx;
  color: $brand-primary;
  border: 1px solid rgba(47, 111, 235, 0.18);
  border-radius: 999rpx;
  background: $brand-primary-light;
  font-size: $font-size-caption;
}

.tag-chip__remove {
  font-size: 28rpx;
  line-height: 1;
}

.tag-suggestion {
  @include button-reset;
  height: auto;
  line-height: 1.4;
}
</style>