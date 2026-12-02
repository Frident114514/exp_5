<template>
  <view class="filters">
    <view class="filters__row">
      <text class="filters__label">日期</text>
      <picker class="filters__picker" mode="date" :value="filters.from" :end="filters.to || today" @change="onFromChange">
        <view class="filters__chip" :class="{ 'filters__chip--active': filters.from }">
          {{ filters.from || '开始日期' }}
        </view>
      </picker>
      <text class="filters__sep">至</text>
      <picker class="filters__picker" mode="date" :value="filters.to" :start="filters.from || ''" :end="today" @change="onToChange">
        <view class="filters__chip" :class="{ 'filters__chip--active': filters.to }">
          {{ filters.to || '结束日期' }}
        </view>
      </picker>
      <text v-if="filters.from || filters.to" class="filters__reset" @tap="clearDates">×</text>
    </view>

    <view class="filters__row">
      <text class="filters__label">标签</text>
      <scroll-view class="filters__tags" scroll-x>
        <view class="filters__tags-inner">
          <view
            v-for="tag in allTags"
            :key="tag"
            class="filters__chip"
            :class="{ 'filters__chip--active': filters.tag === tag }"
            @tap="toggleTag(tag)"
          >
            #{{ tag }}
          </view>
          <text v-if="!allTags.length" class="filters__hint">暂无可选标签，可直接输入</text>
        </view>
      </scroll-view>
    </view>

    <view class="filters__row">
      <input
        v-model="tagDraft"
        class="filters__input"
        type="text"
        confirm-type="search"
        placeholder="输入标签，如 校园"
        @confirm="applyTagDraft"
      />
      <button class="filters__apply" size="mini" @tap="applyTagDraft">按标签筛选</button>
      <text v-if="hasAny" class="filters__clear" @tap="clearAll">清空筛选</text>
    </view>

    <text v-if="rangeError" class="filters__error">{{ rangeError }}</text>
  </view>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { EMPTY_FILTERS, filterSummary, hasActiveFilters, type FeedFilters } from '@/utils/filters.ts'
import { formatDate } from '@/utils/format.ts'

const props = withDefaults(
  defineProps<{
    filters: FeedFilters
    /** 已加载动态中出现过的标签，作为快捷选项；没有时不展示。 */
    availableTags?: string[]
  }>(),
  { availableTags: () => [] },
)

const emit = defineEmits<{ (event: 'change', filters: FeedFilters): void }>()

const tagDraft = ref('')
const rangeError = ref('')
const today = formatDate(new Date())

const hasAny = computed(() => hasActiveFilters(props.filters))
const allTags = computed(() => {
  const result: string[] = []
  for (const tag of [...props.availableTags, props.filters.tag]) {
    const name = (tag ?? '').trim()
    if (!name || result.includes(name)) continue
    result.push(name)
    if (result.length >= 12) break
  }
  return result
})

watch(
  () => props.filters.tag,
  (tag) => {
    tagDraft.value = tag
  },
  { immediate: true },
)

function emitChange(next: FeedFilters): void {
  emit('change', { from: next.from, to: next.to, tag: next.tag })
}

function onFromChange(event: { detail: { value: string } }): void {
  const from = event.detail.value
  if (props.filters.to && from > props.filters.to) {
    rangeError.value = '开始日期不能晚于结束日期'
    return
  }
  rangeError.value = ''
  emitChange({ ...props.filters, from })
}

function onToChange(event: { detail: { value: string } }): void {
  const to = event.detail.value
  if (props.filters.from && to < props.filters.from) {
    rangeError.value = '结束日期不能早于开始日期'
    return
  }
  rangeError.value = ''
  emitChange({ ...props.filters, to })
}

function clearDates(): void {
  rangeError.value = ''
  emitChange({ ...props.filters, from: '', to: '' })
}

function toggleTag(tag: string): void {
  emitChange({ ...props.filters, tag: props.filters.tag === tag ? '' : tag })
}

function applyTagDraft(): void {
  const tag = tagDraft.value.trim()
  emitChange({ ...props.filters, tag })
}

function clearAll(): void {
  rangeError.value = ''
  tagDraft.value = ''
  emitChange({ ...EMPTY_FILTERS })
}

/** 供页面展示当前条件摘要（模板也可直接用 filterSummary）。 */
const summary = computed(() => filterSummary(props.filters))
defineExpose({ summary })
</script>

<style scoped>
.filters {
  margin-bottom: 20rpx;
  padding: 20rpx 24rpx;
  background-color: #ffffff;
  border-radius: 20rpx;
}

.filters__row {
  display: flex;
  align-items: center;
  margin-bottom: 16rpx;
}

.filters__row:last-child {
  margin-bottom: 0;
}

.filters__label {
  flex-shrink: 0;
  width: 72rpx;
  font-size: 24rpx;
  color: #8a93a5;
}

.filters__picker {
  flex-shrink: 0;
}

.filters__chip {
  padding: 8rpx 20rpx;
  margin-right: 12rpx;
  border-radius: 28rpx;
  background-color: #f2f4f8;
  font-size: 24rpx;
  color: #59616f;
}

.filters__chip--active {
  background-color: #e7eeff;
  color: #3a6ff2;
  font-weight: 600;
}

.filters__sep {
  margin: 0 10rpx;
  font-size: 22rpx;
  color: #a0a7b6;
}

.filters__reset {
  margin-left: 12rpx;
  font-size: 30rpx;
  color: #a0a7b6;
}

.filters__tags {
  flex: 1;
  width: 0;
  white-space: nowrap;
}

.filters__tags-inner {
  display: flex;
  align-items: center;
}

.filters__hint {
  font-size: 22rpx;
  color: #b6bcc8;
}

.filters__input {
  flex: 1;
  height: 60rpx;
  padding: 0 18rpx;
  border-radius: 12rpx;
  background-color: #f6f7fa;
  font-size: 24rpx;
  color: #2b3242;
}

.filters__apply {
  flex-shrink: 0;
  margin-left: 12rpx;
  padding: 0 20rpx;
  height: 60rpx;
  line-height: 60rpx;
  font-size: 22rpx;
  color: #ffffff;
  background-color: #3a6ff2;
  border-radius: 12rpx;
}

.filters__apply::after {
  border: none;
}

.filters__clear {
  flex-shrink: 0;
  margin-left: 16rpx;
  font-size: 22rpx;
  color: #e5484d;
}

.filters__error {
  display: block;
  margin-top: 8rpx;
  font-size: 22rpx;
  color: #e5484d;
}
</style>
