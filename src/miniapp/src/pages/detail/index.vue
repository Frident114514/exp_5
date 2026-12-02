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

      <VideoPlayer v-if="videoMedia" :src="videoSrc" />
      <MediaPlaceholder v-if="imageMedia.length" :media="imageMedia" variant="detail" />

      <view class="detail__meta">
        <text class="detail__meta-label">标签</text>
        <TagRow v-if="post.tags && post.tags.length" :tags="post.tags" />
        <text v-else class="detail__meta-empty">未添加标签</text>
      </view>

      <view class="summary">
        <view class="summary__head">
          <text class="summary__title">评分摘要</text>
          <text class="summary__tag">平均分 · 人数</text>
        </view>
        <RatingSummary :rating="post.rating" show-hint show-my-score :my-score="myScore" />

        <view v-if="interactionAllowed" class="summary__actions">
          <RatingInput v-model="draftScore" :submitting="ratingSubmitting" @submit="onRateSubmit" />
        </view>
        <view v-else class="guard">
          <text class="guard__text">{{ interactionHintText }}</text>
          <button v-if="interactionBlock === 'login'" class="guard__login" size="mini" @tap="loginForInteraction">
            去登录
          </button>
        </view>
      </view>

      <CommentList
        :items="comments"
        :status="commentsStatus"
        :total="commentsTotal"
        :has-more="commentsHasMore"
        :loading-more="commentsLoadingMore"
        :error-message="commentsError"
        :load-more-error="commentsLoadMoreError"
        @load-more="loadMoreComments"
        @retry="retryComments"
      />

      <view class="compose">
        <CommentInput
          v-if="interactionAllowed"
          v-model="commentText"
          :submitting="commentSubmitting"
          :error="commentError"
          @submit="onCommentSubmit"
        />
        <view v-else class="guard">
          <text class="guard__text">{{ interactionHintText }}</text>
          <button v-if="interactionBlock === 'login'" class="guard__login" size="mini" @tap="loginForInteraction">
            去登录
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
import CommentInput from '@/components/CommentInput.vue'
import CommentList from '@/components/CommentList.vue'
import MediaPlaceholder from '@/components/MediaPlaceholder.vue'
import RatingInput from '@/components/RatingInput.vue'
import RatingSummary from '@/components/RatingSummary.vue'
import StatePanel from '@/components/StatePanel.vue'
import TagRow from '@/components/TagRow.vue'
import VideoPlayer from '@/components/VideoPlayer.vue'
import { createComment, listComments } from '@/api/comments.ts'
import { submitRating } from '@/api/ratings.ts'
import { postsApi } from '@/api/posts.ts'
import { describeError, isNotFound } from '@/api/errors.ts'
import { absoluteMediaUrl } from '@/config/env.ts'
import { authStore } from '@/stores/auth.ts'
import { formatDateTime } from '@/utils/format.ts'
import {
  checkInteraction,
  interactionHint,
  type InteractionBlockReason,
} from '@/utils/interaction.ts'
import { currentRouteUrl, redirectToLogin } from '@/utils/navigate.ts'
import type { Comment, PostDetail } from '@/api/types.ts'

type DetailStatus = 'loading' | 'ready' | 'error' | 'notfound'
type CommentsStatus = 'loading' | 'ready' | 'error'

const post = ref<PostDetail | null>(null)
const status = ref<DetailStatus>('loading')
const errorMessage = ref('')
let currentPostId = 0
let requestToken = 0

const myScore = ref<number | null>(null)
const draftScore = ref<number | null>(null)
const ratingSubmitting = ref(false)

const comments = ref<Comment[]>([])
const commentsStatus = ref<CommentsStatus>('loading')
const commentsTotal = ref(0)
const commentsPage = ref(0)
const commentsLoadingMore = ref(false)
const commentsError = ref('')
const commentsLoadMoreError = ref('')
let commentsToken = 0

const commentText = ref('')
const commentSubmitting = ref(false)
const commentError = ref('')

const authorName = computed(() => post.value?.author?.nickname || '匿名用户')
const avatarText = computed(() => Array.from(authorName.value)[0] || '?')
const timeText = computed(() => formatDateTime(post.value?.createdAt))
const bodyText = computed(() => (post.value?.text ?? '').trim())

const videoMedia = computed(() => post.value?.media?.find((item) => item.type === 'VIDEO') ?? null)
const imageMedia = computed(() =>
  Array.isArray(post.value?.media) ? post.value!.media.filter((item) => item.type === 'IMAGE') : [],
)
const videoSrc = computed(() => (videoMedia.value ? absoluteMediaUrl(videoMedia.value.url) : ''))

/** 登录态在 onLoad 恢复后再计算，避免直接进入详情页时误显示“未登录”。 */
const interactionBlock = computed<InteractionBlockReason>(() =>
  checkInteraction(authStore.isLoggedIn ? authStore.user : null, post.value?.author?.id ?? 0),
)
const interactionAllowed = computed(() => interactionBlock.value === '')
const interactionHintText = computed(() => interactionHint(interactionBlock.value))
const commentsHasMore = computed(() => comments.value.length < commentsTotal.value)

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
  myScore.value = null
  draftScore.value = null
  try {
    const result = await postsApi.detail(postId)
    if (token !== requestToken) return
    post.value = result
    status.value = 'ready'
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

/** 评论分页：第一页替换，后续页码追加；失败保留已加载内容。 */
async function loadComments(page: number): Promise<void> {
  const postId = currentPostId
  if (!postId) return
  const token = ++commentsToken
  commentsError.value = ''
  commentsLoadMoreError.value = ''
  if (page <= 1) {
    commentsStatus.value = 'loading'
    commentsPage.value = 0
  } else {
    commentsLoadingMore.value = true
  }
  try {
    const result = await listComments(postId, { page, pageSize: 10 })
    if (token !== commentsToken) return
    commentsTotal.value = result.total
    commentsPage.value = result.page
    const merged = page <= 1 ? result.items : [...comments.value, ...result.items]
    // 发布新评论会让服务端分页偏移一页，按 id 去重避免同一条重复出现。
    comments.value = merged.filter((item, index) => merged.findIndex((x) => x.id === item.id) === index)
    commentsStatus.value = 'ready'
  } catch (error) {
    if (token !== commentsToken) return
    if (page <= 1) {
      commentsError.value = describeError(error)
      commentsStatus.value = 'error'
    } else {
      commentsLoadMoreError.value = describeError(error)
    }
  } finally {
    if (page > 1) commentsLoadingMore.value = false
  }
}

function retryComments(): void {
  void loadComments(1)
}

function loadMoreComments(): void {
  if (commentsLoadingMore.value || !commentsHasMore.value) return
  void loadComments(commentsPage.value + 1)
}

async function onRateSubmit(score: number): Promise<void> {
  if (!post.value || !interactionAllowed.value) return
  ratingSubmitting.value = true
  try {
    const result = await submitRating(post.value.id, score)
    post.value.rating = result.rating
    myScore.value = result.score
    draftScore.value = result.score
    uni.showToast({ title: '评分已保存', icon: 'success' })
  } catch (error) {
    uni.showToast({ title: describeError(error), icon: 'none' })
  } finally {
    ratingSubmitting.value = false
  }
}

async function onCommentSubmit(content: string): Promise<void> {
  if (!post.value || !interactionAllowed.value) return
  commentSubmitting.value = true
  commentError.value = ''
  try {
    const created = await createComment(post.value.id, content)
    // 响应不含正文，用本地提交内容回填，顺序保持在最前。
    comments.value = [{ ...created, content }, ...comments.value]
    commentsTotal.value += 1
    commentText.value = ''
    uni.showToast({ title: '评论已发布', icon: 'success' })
  } catch (error) {
    // 关键：任何失败（含未定义错误码的敏感词拒绝）都保留输入，只提示原因。
    commentError.value = describeError(error)
  } finally {
    commentSubmitting.value = false
  }
}

function loginForInteraction(): void {
  redirectToLogin(currentRouteUrl())
}

onLoad((query) => {
  authStore.load()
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

.summary__actions {
  margin-top: 18rpx;
  padding-top: 18rpx;
  border-top: 1rpx solid #eef0f4;
}

.guard {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-top: 16rpx;
}

.guard__text {
  flex: 1;
  font-size: 22rpx;
  color: #a0a7b6;
}

.guard__login {
  margin-left: 16rpx;
  padding: 0 28rpx;
  height: 56rpx;
  line-height: 56rpx;
  font-size: 22rpx;
  color: #ffffff;
  background-color: #3a6ff2;
  border-radius: 28rpx;
}

.guard__login::after {
  border: none;
}

.compose {
  margin-top: 20rpx;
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
