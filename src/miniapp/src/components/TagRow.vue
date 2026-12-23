<template>
  <view v-if="list.length" class="tags">
    <text v-for="tag in list" :key="tag" class="tags__item"># {{ tag }}</text>
  </view>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { normalizeTags } from '@/utils/post.ts'

const props = withDefaults(
  defineProps<{
    tags: string[]
    limit?: number
  }>(),
  { limit: 5 },
)

const list = computed(() => normalizeTags(props.tags, props.limit))
</script>

<style scoped>
.tags {
  display: flex;
  align-items: center;
  overflow-x: auto;
  white-space: nowrap;
  gap: 12rpx;
  margin-top: 16rpx;
}

.tags__item {
  flex: none;
  line-height: 32rpx;
  padding: 4rpx 16rpx;
  border-radius: 999rpx;
  background-color: #eef5f4;
  color: var(--primary);
  font-size: 22rpx;
}
</style>
