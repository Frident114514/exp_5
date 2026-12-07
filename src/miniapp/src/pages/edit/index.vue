<script setup lang="ts">
/**
 * 编辑动态 · 维护人：M06
 * 加载真实媒体和标签；保存时显式提交完整当前列表，只改文字也不会误删原内容。
 */
import { computed, ref } from 'vue'
import { onLoad } from '@dcloudio/uni-app'
import AppButton from '@/components/AppButton.vue'
import MediaEditor from '@/components/MediaEditor.vue'
import TagEditor from '@/components/TagEditor.vue'
import AiAssistPanel from '@/components/AiAssistPanel.vue'
import StateView from '@/components/StateView.vue'
import { ensureCurrentUser, getPostApi } from '@/api/runtime.ts'
import type { PostView } from '@/api/types.ts'
import { countCodePoints, POST_TEXT_MAX_LENGTH } from '@/utils/postRules.ts'
import { toEditableMediaItem, type EditableMediaItem } from '@/utils/media.ts'
import { appendSummaryToText, isSuggestionCurrent, validatePostDraft } from '@/utils/submission.ts'
import { getErrorMessage } from '@/utils/errors.ts'
import { goBack, requireLogin } from '@/utils/navigate.ts'
import { confirmAction } from '@/utils/feedback.ts'

type SaveStatus = 'idle' | 'saving' | 'success' | 'error'

const postId = ref<number | null>(null)
const post = ref<PostView | null>(null)
const loading = ref(true)
const loadError = ref('')
const text = ref('')
const media = ref<EditableMediaItem[]>([])
const tags = ref<string[]>([])
const suggestedTags = ref<string[]>([])
const tagSuggestionSource = ref('')
const summaryDraft = ref('')
const summarySource = ref('')
const saveStatus = ref<SaveStatus>('idle')
const saveError = ref('')
let initialSnapshot = ''

const textLength = computed(() => countCodePoints(text.value))
const tagsFresh = computed(() => suggestedTags.value.length > 0 && isSuggestionCurrent(tagSuggestionSource.value, text.value))
const summaryFresh = computed(() => summaryDraft.value.trim().length > 0 && isSuggestionCurrent(summarySource.value, text.value))
const saving = computed(() => saveStatus.value === 'saving')
const dirty = computed(() => snapshot() !== initialSnapshot)

onLoad((options) => {
  if (!requireLogin()) return
  const id = Number(options?.postId)
  if (!Number.isInteger(id) || id < 1) {
    loadError.value = '缺少有效的动态 ID'
    loading.value = false
    return
  }
  postId.value = id
  void loadPost(id)
})

function snapshot(): string {
  return JSON.stringify({
    text: text.value,
    mediaIds: media.value.map((item) => item.mediaId ?? 0),
    tags: tags.value,
  })
}

async function loadPost(id: number): Promise<void> {
  loading.value = true
  loadError.value = ''
  try {
    const currentUser = await ensureCurrentUser()
    const result = await getPostApi().detail(id)
    if (result.author.id !== currentUser.id) throw new Error('只能编辑本人动态')
    post.value = result
    text.value = result.text
    media.value = result.media.map(toEditableMediaItem)
    tags.value = [...result.tags]
    initialSnapshot = snapshot()
  } catch (error) {
    loadError.value = getErrorMessage(error)
  } finally {
    loading.value = false
  }
}

function clearServerError(): void {
  if (saveStatus.value === 'error') {
    saveStatus.value = 'idle'
    saveError.value = ''
  }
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

async function save(): Promise<void> {
  if (!post.value || saving.value) return
  saveError.value = ''
  const draft = validatePostDraft(text.value, media.value, tags.value)
  if (!draft.valid) {
    saveError.value = draft.message
    saveStatus.value = 'error'
    return
  }

  saveStatus.value = 'saving'
  try {
    const updated = await getPostApi().edit(post.value.id, {
      text: draft.text,
      mediaIds: draft.mediaIds,
      tags: draft.tags,
    })
    post.value = updated
    text.value = updated.text
    media.value = updated.media.map(toEditableMediaItem)
    tags.value = [...updated.tags]
    initialSnapshot = snapshot()
    suggestedTags.value = []
    summaryDraft.value = ''
    saveStatus.value = 'success'
  } catch (error) {
    // 保存失败保留正文、媒体和标签，服务端敏感词提示可直接展示。
    saveError.value = getErrorMessage(error)
    saveStatus.value = 'error'
  }
}

async function cancel(): Promise<void> {
  if (dirty.value) {
    const confirmed = await confirmAction('当前修改尚未保存，确定退出吗？', '取消编辑')
    if (!confirmed) return
  }
  goBack()
}
</script>

<template>
  <view class="page safe-bottom">
    <StateView
      :status="loading ? 'loading' : loadError ? 'error' : 'ready'"
      :description="loadError"
      title="无法编辑此动态"
      retry-text="重新加载"
      @retry="postId && loadPost(postId)"
    >
      <view class="section">
        <text class="section__title">动态 #{{ post?.id }}</text>
        <text class="section__desc">{{ post?.author.nickname }} · 作者 ID {{ post?.author.id }}</text>
      </view>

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
          :disabled="saving"
          :maxlength="-1"
          placeholder="请输入动态正文"
          placeholder-class="form-placeholder"
          @input="clearServerError"
        />
      </view>

      <view class="section">
        <MediaEditor v-model="media" :disabled="saving" @update:model-value="clearServerError" />
      </view>

      <view class="section">
        <AiAssistPanel
          :text="text"
          :disabled="saving"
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
          :disabled="saving"
          @update:model-value="clearServerError"
        />
      </view>

      <view class="section">
        <TagEditor v-model="tags" :disabled="saving" @update:model-value="clearServerError" />
      </view>

      <view v-if="summaryDraft" class="section">
        <text class="section__title">摘要建议</text>
        <text v-if="!summaryFresh" class="form-error">正文已修改，旧摘要不再对应当前正文，请重新生成。</text>
        <textarea
          v-model="summaryDraft"
          class="summary-textarea"
          :disabled="saving || !summaryFresh"
          :maxlength="-1"
        />
        <view class="row">
          <AppButton type="secondary" :block="false" :disabled="!summaryFresh" @click="adoptSummary">插入正文</AppButton>
          <AppButton type="ghost" :block="false" @click="discardSummary">放弃建议</AppButton>
        </view>
      </view>

      <view v-if="saveError" class="section form-error">{{ saveError }}</view>
      <view v-if="saveStatus === 'success'" class="section success-panel">
        <text class="section__title">修改已保存</text>
        <text class="section__desc">媒体、标签与正文已按当前页面内容更新。</text>
      </view>

      <view class="section action-stack">
        <AppButton v-if="saveStatus !== 'success'" type="primary" size="large" :loading="saving" @click="save">
          {{ saving ? '保存中…' : '保存修改' }}
        </AppButton>
        <AppButton v-else type="primary" @click="goBack">返回我的动态</AppButton>
        <AppButton type="ghost" :disabled="saving" @click="cancel">取消</AppButton>
      </view>
    </StateView>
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

.success-panel {
  border-color: rgba(24, 169, 119, 0.24);
  background: #effaf5;
}

.action-stack {
  display: flex;
  flex-direction: column;
  gap: $space-sm;
}
</style>