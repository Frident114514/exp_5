<script setup lang="ts">
/**
 * 发布动态 · 维护人：M06
 * 真实图片/视频上传、标签、模型建议、失败保留输入和 M05 视觉规范。
 */
import { computed, ref } from 'vue'
import { onShow } from '@dcloudio/uni-app'
import AppButton from '@/components/AppButton.vue'
import MediaEditor from '@/components/MediaEditor.vue'
import TagEditor from '@/components/TagEditor.vue'
import AiAssistPanel from '@/components/AiAssistPanel.vue'
import { getPostApi } from '@/api/runtime.ts'
import { countCodePoints, POST_TEXT_MAX_LENGTH } from '@/utils/postRules.ts'
import { appendSummaryToText, isSuggestionCurrent, validatePostDraft } from '@/utils/submission.ts'
import { getErrorMessage } from '@/utils/errors.ts'
import { goBack, requireLogin } from '@/utils/navigate.ts'
import { confirmAction } from '@/utils/feedback.ts'
import type { EditableMediaItem } from '@/utils/media.ts'

type SubmitStatus = 'idle' | 'submitting' | 'success' | 'error'

const text = ref('')
const media = ref<EditableMediaItem[]>([])
const tags = ref<string[]>([])
const suggestedTags = ref<string[]>([])
const tagSuggestionSource = ref('')
const summaryDraft = ref('')
const summarySource = ref('')
const submitStatus = ref<SubmitStatus>('idle')
const submitError = ref('')
const createdPostId = ref<number | null>(null)

const textLength = computed(() => countCodePoints(text.value))
const tagsFresh = computed(() => suggestedTags.value.length > 0 && isSuggestionCurrent(tagSuggestionSource.value, text.value))
const summaryFresh = computed(() => summaryDraft.value.trim().length > 0 && isSuggestionCurrent(summarySource.value, text.value))
const hasDraft = computed(() => text.value.trim().length > 0 || media.value.length > 0 || tags.value.length > 0)
const submitting = computed(() => submitStatus.value === 'submitting')

onShow(() => {
  requireLogin()
})

function clearServerError(): void {
  if (submitStatus.value === 'error') {
    submitStatus.value = 'idle'
    submitError.value = ''
  }
}

function handleTextInput(): void {
  clearServerError()
}

function handleSuggestedTags(nextTags: string[], sourceText: string): void {
  suggestedTags.value = nextTags
  tagSuggestionSource.value = sourceText
}

function handleSuggestedSummary(summary: string, sourceText: string): void {
  summaryDraft.value = summary
  summarySource.value = sourceText
}

function adoptSummary(): void {
  if (!summaryFresh.value) return
  text.value = appendSummaryToText(text.value, summaryDraft.value)
  summaryDraft.value = ''
  summarySource.value = ''
  suggestedTags.value = []
  tagSuggestionSource.value = ''
  clearServerError()
}

function discardSummary(): void {
  summaryDraft.value = ''
  summarySource.value = ''
}

async function cancel(): Promise<void> {
  if (hasDraft.value) {
    const confirmed = await confirmAction('当前正文、媒体或标签尚未发布，确定退出吗？', '取消发布')
    if (!confirmed) return
  }
  goBack()
}

async function submit(): Promise<void> {
  if (submitting.value) return
  submitError.value = ''
  const draft = validatePostDraft(text.value, media.value, tags.value)
  if (!draft.valid) {
    submitError.value = draft.message
    submitStatus.value = 'error'
    return
  }

  submitStatus.value = 'submitting'
  try {
    const result = await getPostApi().create({
      text: draft.text,
      mediaIds: draft.mediaIds,
      tags: draft.tags,
    })
    createdPostId.value = result.id
    submitStatus.value = 'success'
  } catch (error) {
    // 敏感词、网络等发布错误都保留正文/媒体/标签，修改后可重试。
    submitError.value = getErrorMessage(error)
    submitStatus.value = 'error'
  }
}

function openMyPosts(): void {
  uni.redirectTo({ url: '/pages/my-posts/index' })
}

function continuePublishing(): void {
  text.value = ''
  media.value = []
  tags.value = []
  suggestedTags.value = []
  summaryDraft.value = ''
  tagSuggestionSource.value = ''
  summarySource.value = ''
  createdPostId.value = null
  submitError.value = ''
  submitStatus.value = 'idle'
}
</script>

<template>
  <view class="page safe-bottom">
    <view class="section">
      <text class="section__title">发布动态</text>
      <text class="section__desc">支持纯文本、1–9 张图片或 1 个 MP4 视频，可添加最多 5 个标签。</text>
    </view>

    <view v-if="submitStatus === 'success'" class="section">
      <text class="section__title">发布成功</text>
      <text class="section__desc">动态 #{{ createdPostId }} 已创建。</text>
      <view class="stack action-stack">
        <AppButton type="primary" @click="openMyPosts">查看我的动态</AppButton>
        <AppButton type="secondary" @click="continuePublishing">继续发布</AppButton>
      </view>
    </view>

    <template v-else>
      <view class="section">
        <view class="row">
          <text class="section__title">动态正文</text>
          <text :class="['text-caption', { 'text-danger': textLength > POST_TEXT_MAX_LENGTH }]">
            {{ textLength }} / {{ POST_TEXT_MAX_LENGTH }}
          </text>
        </view>
        <textarea
          v-model="text"
          class="post-textarea"
          :disabled="submitting"
          :maxlength="-1"
          placeholder="分享今天发生的事情……"
          placeholder-class="form-placeholder"
          @input="handleTextInput"
        />
      </view>

      <view class="section">
        <MediaEditor v-model="media" :disabled="submitting" @update:model-value="clearServerError" />
      </view>

      <view class="section">
        <AiAssistPanel
          :text="text"
          :disabled="submitting"
          @tags="handleSuggestedTags"
          @summary="handleSuggestedSummary"
        />
      </view>

      <view v-if="suggestedTags.length" class="section">
        <text class="section__title">推荐标签</text>
        <text v-if="!tagsFresh" class="form-error">正文已修改，请重新生成标签后再采用。</text>
        <TagEditor
          v-if="tagsFresh"
          v-model="tags"
          :suggestions="suggestedTags"
          :disabled="submitting"
          @update:model-value="clearServerError"
        />
      </view>

      <view class="section">
        <TagEditor v-model="tags" :disabled="submitting" @update:model-value="clearServerError" />
      </view>

      <view v-if="summaryDraft" class="section">
        <text class="section__title">摘要建议</text>
        <text v-if="!summaryFresh" class="form-error">正文已修改，旧摘要不再对应当前正文，请重新生成。</text>
        <textarea
          v-model="summaryDraft"
          class="summary-textarea"
          :disabled="submitting || !summaryFresh"
          :maxlength="-1"
        />
        <view class="row">
          <AppButton type="secondary" :block="false" :disabled="!summaryFresh" @click="adoptSummary">插入正文</AppButton>
          <AppButton type="ghost" :block="false" @click="discardSummary">放弃建议</AppButton>
        </view>
      </view>

      <view v-if="submitError" class="section form-error">{{ submitError }}</view>

      <view class="section action-stack">
        <AppButton type="primary" size="large" :loading="submitting" @click="submit">
          {{ submitting ? '发布中…' : '发布动态' }}
        </AppButton>
        <AppButton type="ghost" :disabled="submitting" @click="cancel">取消</AppButton>
      </view>
    </template>
  </view>
</template>

<style lang="scss" scoped>
.post-textarea,
.summary-textarea {
  width: 100%;
  min-height: 300rpx;
  padding: $space-md;
  font-size: $font-size-body;
  line-height: $line-height-base;
  color: $text-primary;
  border: 1px solid $border-color;
  border-radius: $radius-md;
  background: $bg-card;
}

.summary-textarea {
  min-height: 180rpx;
  margin-bottom: $space-sm;
}

.text-danger {
  color: $color-danger;
}

.action-stack {
  margin-top: $space-sm;
}
</style>