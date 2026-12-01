<script setup lang="ts">
/** 模型建议按钮 · 维护人：M06；结果需页面显式确认后采用 */
import { computed, ref } from 'vue'
import AppButton from './AppButton.vue'
import { aiAssistApi } from '@/api/ai.ts'
import { getErrorMessage } from '@/utils/errors.ts'
import { normalizeTagValues } from '@/utils/tags.ts'

const props = defineProps<{
  text: string
  disabled?: boolean
}>()

const emit = defineEmits<{
  tags: [tags: string[], sourceText: string]
  summary: [summary: string, sourceText: string]
}>()

const tagLoading = ref(false)
const summaryLoading = ref(false)
const tagError = ref('')
const summaryError = ref('')
const tagSuccess = ref('')
const summarySuccess = ref('')

const canRequest = computed(() => props.text.trim().length > 0)

async function recommendTags(): Promise<void> {
  if (!canRequest.value || tagLoading.value || props.disabled) return
  const sourceText = props.text
  tagLoading.value = true
  tagError.value = ''
  tagSuccess.value = ''
  try {
    const tags = normalizeTagValues(await aiAssistApi.recommendTags(sourceText.trim()))
    if (!tags.length) throw new Error('模型未返回可用标签')
    emit('tags', tags, sourceText)
    tagSuccess.value = `已生成 ${tags.length} 个建议标签`
  } catch (error) {
    tagError.value = getErrorMessage(error)
  } finally {
    tagLoading.value = false
  }
}

async function generateSummary(): Promise<void> {
  if (!canRequest.value || summaryLoading.value || props.disabled) return
  const sourceText = props.text
  summaryLoading.value = true
  summaryError.value = ''
  summarySuccess.value = ''
  try {
    const summary = await aiAssistApi.generateSummary(sourceText.trim())
    emit('summary', summary, sourceText)
    summarySuccess.value = '摘要已生成，请在下方确认是否采用'
  } catch (error) {
    summaryError.value = getErrorMessage(error)
  } finally {
    summaryLoading.value = false
  }
}
</script>

<template>
  <view class="ai-panel">
    <view>
      <text class="section__title">智能辅助</text>
      <text class="section__desc">模型结果只作为建议，不会自动覆盖正文或标签。</text>
    </view>
    <view class="ai-panel__actions">
      <AppButton type="secondary" :block="false" :disabled="!canRequest || disabled" :loading="tagLoading" @click="recommendTags">
        推荐标签
      </AppButton>
      <AppButton type="ghost" :block="false" :disabled="!canRequest || disabled" :loading="summaryLoading" @click="generateSummary">
        生成摘要
      </AppButton>
    </view>
    <text v-if="tagError" class="form-error">{{ tagError }}</text>
    <text v-else-if="tagSuccess" class="text-caption">{{ tagSuccess }}</text>
    <text v-if="summaryError" class="form-error">{{ summaryError }}</text>
    <text v-else-if="summarySuccess" class="text-caption">{{ summarySuccess }}</text>
  </view>
</template>

<style lang="scss" scoped>
.ai-panel {
  display: flex;
  flex-direction: column;
  gap: $space-sm;

  &__actions {
    display: flex;
    flex-wrap: wrap;
    gap: $space-sm;
  }
}
</style>