<template>
  <view class="page">
    <StatePanel v-if="status === 'loading'" variant="loading" description="正在加载动态详情…" />

    <StatePanel
      v-else-if="status === 'notfound'"
      variant="notfound"
      title="动态不存在或已删除"
      description="这条动态可能已被作者或管理员删除，无法继续查看"
      action-text="返回广场"
      @action="backToSquare"
    />

    <StatePanel
      v-else-if="status === 'error'"
      variant="error"
      :description="errorMessage"
      action-text="重新加载"
      @action="retry"
    />

    <view v-else-if="post" class="detail">
      <view class="detail__head">
        <view class="detail__avatar">{{ avatarText }}</view>
        <view class="detail__head-main">
          <text class="detail__author">{{ authorName }}</text>
          <text class="detail__time">{{ timeText }}</text>
        </view>
        <text class="detail__id">#{{ post.id }}</text>
      </view>

      <text v-if="bodyText" class="detail__text" selectable>{{ bodyText }}</text>
      <text v-else class="detail__text detail__text--muted">（无正文，仅媒体内容）</text>

      <MediaPlaceholder v-if="hasMedia" :media="post.media" variant="detail" />

      <view class="detail__meta">
        <text class="detail__meta-label">标签</text>
        <TagRow v-if="post.tags && post.tags.length" :tags="post.tags" />
        <text v-else class="detail__meta-empty">未添加标签</text>
      </view>

      <view class="summary">
        <view class="summary__head">
          <text class="summary__title">评分摘要</text>
        </view>
        <RatingSummary :rating="post.rating" show-hint />
        <view v-if="canInteract" class="rating-control">
          <text class="summary__hint">{{ myScore ? `本次页面已提交 ${myScore} 分，可再次选择修改` : '选择 1–5 分提交评分' }}</text>
          <view class="rating-control__choices">
            <button
              v-for="score in ratingChoices"
              :key="score"
              class="score-choice"
              :class="{ 'score-choice--selected': myScore === score }"
              :disabled="ratingSubmitting"
              @tap="submitRating(score)"
            >{{ score }}</button>
          </view>
          <text v-if="ratingMessage" class="feedback" :class="{ 'feedback--error': ratingFailed }">
            {{ ratingMessage }}
          </text>
        </view>
        <view v-else class="access-note">
          <text>{{ interactionAccessMessage }}</text>
          <button v-if="!authStore.isLoggedIn" class="text-action" @tap="goLogin">登录</button>
        </view>
      </view>

      <view class="comments">
        <view class="comments__head">
          <text class="summary__title">评论</text>
          <text class="comments__count">{{ commentPage.total }} 条</text>
        </view>

        <view v-if="canInteract" class="comment-form">
          <textarea
            v-model="commentText"
            class="comment-form__input"
            :maxlength="-1"
            :disabled="commentSubmitting"
            placeholder="写下你的评论（1–500 字）"
            @input="clearCommentFeedback"
          />
          <view class="comment-form__bottom">
            <text :class="['comment-form__length', { 'comment-form__length--error': commentLength > 500 }]">
              {{ commentLength }} / 500
            </text>
            <button class="submit-button" :disabled="commentSubmitting" @tap="submitComment">
              {{ commentSubmitting ? '提交中…' : '发表评论' }}
            </button>
          </view>
          <text v-if="commentMessage" class="feedback" :class="{ 'feedback--error': commentFailed }">
            {{ commentMessage }}
          </text>
        </view>
        <text v-else class="access-note">{{ interactionAccessMessage }}</text>

        <StatePanel v-if="commentsStatus === 'loading'" variant="loading" description="正在加载评论…" />
        <StatePanel
          v-else-if="commentsStatus === 'error'"
          variant="error"
          :description="commentsError"
          action-text="重试"
          @action="loadComments(commentPage.page)"
        />
        <text v-else-if="commentPage.items.length === 0" class="comments__empty">还没有评论</text>
        <view v-else class="comment-list">
          <view v-for="comment in commentPage.items" :key="comment.id" class="comment-item">
            <view class="comment-item__head">
              <text class="comment-item__author">{{ comment.author.nickname }}</text>
              <text class="comment-item__time">{{ formatDateTime(comment.createdAt) }}</text>
            </view>
            <text class="comment-item__content" selectable>{{ comment.content }}</text>
          </view>
        </view>

        <view v-if="commentPage.total > commentPage.pageSize" class="pagination">
          <button class="page-button" :disabled="commentsStatus === 'loading' || commentPage.page <= 1" @tap="loadComments(commentPage.page - 1)">
            上一页
          </button>
          <text class="pagination__label">{{ commentPage.page }} / {{ commentPageCount }}</text>
          <button class="page-button" :disabled="commentsStatus === 'loading' || commentPage.page >= commentPageCount" @tap="loadComments(commentPage.page + 1)">
            下一页
          </button>
        </view>
      </view>

      <view class="detail__footer">
        <text class="detail__footer-text">内容由 {{ authorName }} 发布</text>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import { onLoad } from '@dcloudio/uni-app'
import MediaPlaceholder from '@/components/MediaPlaceholder.vue'
import RatingSummary from '@/components/RatingSummary.vue'
import StatePanel from '@/components/StatePanel.vue'
import TagRow from '@/components/TagRow.vue'
import { postsApi } from '@/api/posts.ts'
import { interactionApi } from '@/api/interaction.ts'
import { ApiError, describeError, isNotFound } from '@/api/errors.ts'
import { formatDateTime } from '@/utils/format.ts'
import { authStore } from '@/stores/auth.ts'
import { countChars } from '@/utils/validate.ts'
import { openRoute } from '@/utils/navigate.ts'
import type { Comment, PageResult, PostDetail } from '@/api/types.ts'

type DetailStatus = 'loading' | 'ready' | 'error' | 'notfound'

const post = ref<PostDetail | null>(null)
const status = ref<DetailStatus>('loading')
const errorMessage = ref('')
const ratingChoices = [1, 2, 3, 4, 5]
const myScore = ref<number | null>(null)
const ratingSubmitting = ref(false)
const ratingMessage = ref('')
const ratingFailed = ref(false)
const commentText = ref('')
const commentSubmitting = ref(false)
const commentMessage = ref('')
const commentFailed = ref(false)
const commentsStatus = ref<'loading' | 'ready' | 'error'>('loading')
const commentsError = ref('')
const commentPage = ref<PageResult<Comment>>({ items: [], page: 1, pageSize: 10, total: 0 })
let currentPostId = 0
let requestToken = 0

const authorName = computed(() => post.value?.author?.nickname || '匿名用户')
const avatarText = computed(() => Array.from(authorName.value)[0] || '?')
const timeText = computed(() => formatDateTime(post.value?.createdAt))
const bodyText = computed(() => (post.value?.text ?? '').trim())
const hasMedia = computed(
  () => Array.isArray(post.value?.media) && (post.value?.media.length ?? 0) > 0,
)
const currentUserId = computed(() => authStore.user?.id ?? null)
const canInteract = computed(
  () => authStore.isLoggedIn && authStore.user?.role === 'USER' && currentUserId.value !== post.value?.author.id,
)
const interactionAccessMessage = computed(() => {
  if (!authStore.isLoggedIn) return '登录普通用户账号后可以评分和评论。'
  if (authStore.user?.role !== 'USER') return '管理员账号不能参与评分或评论。'
  if (currentUserId.value === post.value?.author.id) return '这是你发布的动态，不能给本人动态评分或评论。'
  return ''
})
const commentLength = computed(() => countChars(commentText.value))
const commentPageCount = computed(() => Math.max(1, Math.ceil(commentPage.value.total / commentPage.value.pageSize)))

/** 校验路由参数：非正整数直接判定为“不存在”，不发无效请求。 */
function parsePostId(raw: unknown): number {
  const value = Number(raw)
  if (!Number.isInteger(value) || value <= 0) return 0
  return value
}

async function loadDetail(postId: number): Promise<void> {
  const token = ++requestToken
  status.value = 'loading'
  errorMessage.value = ''
  try {
    const result = await postsApi.detail(postId)
    if (token !== requestToken) return
    post.value = result
    status.value = 'ready'
    myScore.value = null
    void loadComments(1)
  } catch (error) {
    if (token !== requestToken) return
    if (isNotFound(error)) {
      post.value = null
      status.value = 'notfound'
      return
    }
    errorMessage.value = describeError(error)
    status.value = 'error'
  }
}

async function loadComments(page: number): Promise<void> {
  if (!currentPostId) return
  commentsStatus.value = 'loading'
  commentsError.value = ''
  try {
    commentPage.value = await interactionApi.comments(currentPostId, page, 10)
    commentsStatus.value = 'ready'
  } catch (error) {
    if (isNotFound(error)) {
      post.value = null
      status.value = 'notfound'
      return
    }
    commentsError.value = describeError(error)
    commentsStatus.value = 'error'
  }
}

async function submitRating(score: number): Promise<void> {
  if (!canInteract.value || ratingSubmitting.value) return
  ratingSubmitting.value = true
  ratingMessage.value = ''
  try {
    const result = await interactionApi.rate(currentPostId, score)
    myScore.value = result.score
    if (post.value) post.value.rating = result.rating
    ratingFailed.value = false
    ratingMessage.value = `评分已保存：${result.score} 分；当前 ${result.rating.average ?? '暂无'} 分，共 ${result.rating.count} 人`
  } catch (error) {
    if (isNotFound(error)) {
      post.value = null
      status.value = 'notfound'
      return
    }
    ratingFailed.value = true
    ratingMessage.value = describeError(error)
  } finally {
    ratingSubmitting.value = false
  }
}

function clearCommentFeedback(): void {
  commentMessage.value = ''
  commentFailed.value = false
}

async function submitComment(): Promise<void> {
  if (!canInteract.value || commentSubmitting.value) return
  const content = commentText.value.trim()
  if (!content) {
    commentFailed.value = true
    commentMessage.value = '评论不能为空或只包含空白字符。'
    return
  }
  if (commentLength.value > 500) {
    commentFailed.value = true
    commentMessage.value = '评论不能超过 500 个字符。'
    return
  }
  commentSubmitting.value = true
  clearCommentFeedback()
  try {
    await interactionApi.addComment(currentPostId, content)
    commentText.value = ''
    commentMessage.value = '评论已发布。'
    await loadComments(1)
  } catch (error) {
    if (isNotFound(error)) {
      post.value = null
      status.value = 'notfound'
      return
    }
    commentFailed.value = true
    commentMessage.value = describeError(error)
  } finally {
    commentSubmitting.value = false
  }
}

function goLogin(): void {
  openRoute('login', { redirect: `/pages/detail/index?id=${currentPostId}` })
}

onLoad((query) => {
  const postId = parsePostId(query?.id)
  if (!postId) {
    status.value = 'notfound'
    return
  }
  currentPostId = postId
  void loadDetail(postId)
})

function retry(): void {
  if (currentPostId) void loadDetail(currentPostId)
}

function backToSquare(): void {
  const pages = getCurrentPages()
  if (pages.length > 1) {
    uni.navigateBack()
    return
  }
  uni.reLaunch({ url: '/pages/square/index' })
}
</script>

<style scoped>
.detail {
  padding: 32rpx;
  background-color: #ffffff;
  border-radius: 20rpx;
}

.detail__head {
  display: flex;
  align-items: center;
}

.detail__avatar {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 88rpx;
  height: 88rpx;
  border-radius: 50%;
  background-color: #e7eeff;
  color: #3a6ff2;
  font-size: 34rpx;
  font-weight: 600;
}

.detail__head-main {
  flex: 1;
  display: flex;
  flex-direction: column;
  margin-left: 20rpx;
}

.detail__author {
  font-size: 32rpx;
  font-weight: 600;
  color: #1b2130;
}

.detail__time {
  margin-top: 6rpx;
  font-size: 22rpx;
  color: #9aa2b1;
}

.detail__id {
  font-size: 22rpx;
  color: #c2c8d4;
}

.detail__text {
  display: block;
  margin-top: 28rpx;
  font-size: 30rpx;
  line-height: 1.75;
  color: #2b3242;
  word-break: break-all;
}

.detail__text--muted {
  color: #a0a7b6;
  font-style: italic;
}

.detail__meta {
  margin-top: 28rpx;
  padding-top: 24rpx;
  border-top: 1rpx solid #f0f2f6;
}

.detail__meta-label {
  font-size: 24rpx;
  color: #8a93a5;
}

.detail__meta-empty {
  font-size: 24rpx;
  color: #b6bcc8;
}

.summary {
  margin-top: 28rpx;
  padding: 24rpx;
  border-radius: 16rpx;
  background-color: #fafbfd;
}

.rating-control,
.comments {
  margin-top: 28rpx;
  padding-top: 24rpx;
  border-top: 1rpx solid #f0f2f6;
}

.rating-control__choices,
.pagination,
.comment-form__bottom {
  display: flex;
  align-items: center;
  gap: 12rpx;
}

.rating-control__choices {
  margin-top: 18rpx;
}

.score-choice,
.page-button,
.submit-button {
  min-width: 68rpx;
  min-height: 68rpx;
  margin: 0;
  padding: 0 20rpx;
  border: 1rpx solid #d8dee8;
  border-radius: 8rpx;
  background: #fff;
  color: #303846;
  font-size: 26rpx;
  line-height: 68rpx;
}

.score-choice--selected,
.submit-button {
  border-color: #176b57;
  background: #176b57;
  color: #fff;
}

.score-choice[disabled],
.page-button[disabled],
.submit-button[disabled] {
  opacity: 0.5;
}

.access-note,
.feedback,
.comments__empty {
  display: block;
  margin-top: 16rpx;
  color: #64707e;
  font-size: 24rpx;
  line-height: 1.6;
}

.feedback--error,
.comment-form__length--error {
  color: #b42332;
}

.text-action {
  display: inline;
  margin: 0 0 0 8rpx;
  padding: 0;
  border: 0;
  background: transparent;
  color: #176b57;
  font-size: 24rpx;
}

.comments__head,
.comment-item__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.comments__count,
.comment-item__time,
.comment-form__length,
.pagination__label {
  color: #7b8490;
  font-size: 22rpx;
}

.comment-form {
  margin-top: 20rpx;
}

.comment-form__input {
  box-sizing: border-box;
  width: 100%;
  min-height: 150rpx;
  padding: 18rpx;
  border: 1rpx solid #d8dee8;
  border-radius: 8rpx;
  background: #fff;
  color: #303846;
  font-size: 26rpx;
  line-height: 1.6;
}

.comment-form__bottom {
  justify-content: space-between;
  margin-top: 12rpx;
}

.submit-button {
  min-width: 150rpx;
}

.comment-list {
  margin-top: 18rpx;
}

.comment-item {
  padding: 18rpx 0;
  border-bottom: 1rpx solid #edf0f3;
}

.comment-item__author {
  color: #293442;
  font-size: 24rpx;
  font-weight: 600;
}

.comment-item__content {
  display: block;
  margin-top: 10rpx;
  color: #3e4854;
  font-size: 25rpx;
  line-height: 1.6;
  white-space: pre-wrap;
  word-break: break-word;
}

.pagination {
  justify-content: center;
  margin-top: 20rpx;
}

.page-button {
  min-height: 58rpx;
  font-size: 22rpx;
  line-height: 58rpx;
}

.summary__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.summary__title {
  font-size: 26rpx;
  font-weight: 600;
  color: #23293a;
}

.summary__tag {
  padding: 2rpx 12rpx;
  border-radius: 8rpx;
  background-color: #eef0f4;
  font-size: 20rpx;
  color: #8a93a5;
}

.summary__hint {
  display: block;
  margin-top: 14rpx;
  font-size: 22rpx;
  line-height: 1.6;
  color: #a0a7b6;
}

.detail__footer {
  margin-top: 32rpx;
  padding-top: 20rpx;
  border-top: 1rpx solid #f0f2f6;
  text-align: center;
}

.detail__footer-text {
  font-size: 22rpx;
  color: #b6bcc8;
}
</style>
