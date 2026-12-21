<template>
  <view class="avatar" :style="{ width: px, height: px }">
    <image
      v-if="src && !failed"
      class="avatar__image"
      :src="src"
      mode="aspectFill"
      @error="failed = true"
    />
    <text v-else class="avatar__text" :style="{ fontSize: textSize }">{{ initial }}</text>
  </view>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { absoluteMediaUrl } from '@/config/env.ts'

const props = withDefaults(
  defineProps<{
    url?: string | null
    name?: string
    /** 直径（rpx）。 */
    size?: number
  }>(),
  { url: null, name: '', size: 72 },
)

const failed = ref(false)
watch(
  () => props.url,
  () => {
    failed.value = false
  },
)

const px = computed(() => `${props.size}rpx`)
const textSize = computed(() => `${Math.round(props.size * 0.4)}rpx`)
const src = computed(() => {
  const raw = (props.url ?? '').trim()
  if (!raw) return ''
  return /^https?:\/\//i.test(raw) ? raw : absoluteMediaUrl(raw)
})
const initial = computed(() => Array.from(props.name.trim())[0] || '?')
</script>

<style scoped>
.avatar {
  display: flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
  overflow: hidden;
  border-radius: 50%;
  background-color: #e5f6ef;
}

.avatar__image {
  width: 100%;
  height: 100%;
}

.avatar__text {
  color: var(--primary);
  font-weight: 600;
}
</style>
