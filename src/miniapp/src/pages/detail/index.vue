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
        <view class="detail__author-wrap" @tap="openAuthor">
          <Avatar :url="post.author?.avatarUrl" :name="authorName" :size="88" />
          <view class="detail__head-main">
            <text class="detail__author">{{ authorName }}</text>
            <text class="detail__time">{{ timeText }}</text>
          </view>
        </view>
        <text v-if="businessLabel" class="detail__business" :class="businessClass">{{ businessLabel }}</text>
      </view>

      <text v-if="bodyText" class="detail__text" selectable>{{ bodyText }}</text>
      <text v-else class="detail__text detail__text--muted">分享了一段媒体内容</text>

      <view v-if="hasMedia" class="detail__media">
        <MediaPlaceholder :media="post.media" variant="detail" />
      </view>

      <view v-if="post.tags && post.tags.length" class="detail__meta">
        <TagRow :tags="post.tags" />
      </view>

      <view class="interactions">
        <view class="interaction" :class="{ 'interaction--active': post.liked }" @tap="toggleLike">
          <text class="interaction__icon">{{ post.liked ? '♥' : '♡' }}</text>
          <text class="interaction__text">点赞 {{ likeCount }}</text>
        </view>
        <view class="interaction" @tap="openRating">
          <text class="interaction__icon">★</text>
          <text class="interaction__text">{{ ratingLabel }}</text>
        </view>
        <view class="interaction" @tap="openComment">
          <text class="interaction__icon">💬</text>
          <text class="interaction__text">评论 {{ commentCount }}</text>
        </view>
      </view>

      <view class="rating-box">
        <view class="rating-box__head">
          <text class="rating-box__title">评分</text>
          <text v-if="post.myRating" class="rating-box__mine">我的评分：{{ post.myRating }} 分</text>
          <text v-else class="rating-box__mine rating-box__mine--none">{{ post.rating.count > 0 ? '你还没有评分' : '暂无评分' }}</text>
        </view>
        <RatingSummary :rating="post.rating" show-hint />
      </view>

      <!-- 第三周业务状态：求助 / 缺人 / 失物（M06 预约 + M07 互助聚合） -->
      <view v-if="showBusiness" class="biz">
        <view class="biz__head">
          <text class="biz__title">{{ bizTitle }}</text>
          <text class="biz__status" :class="bizStatusClass">{{ bizStatusText }}</text>
        </view>

        <text v-if="businessLoading" class="biz__hint">正在加载业务状态…</text>
        <text v-else-if="businessError" class="biz__hint biz__hint--warn">{{ businessError }}</text>
        <template v-else-if="biz">
          <view v-if="biz.kind === 'HELP'" class="biz__row">
            <text class="biz__label">解决状态</text>
            <text class="biz__value">{{ biz.helpStatus === 'RESOLVED' ? '已解决' : '未解决' }}</text>
          </view>

          <template v-else-if="biz.gapStatus">
            <view class="biz__grid">
              <view class="biz__stat">
                <text class="biz__stat-num">{{ biz.capacity ?? '—' }}</text>
                <text class="biz__stat-label">名额</text>
              </view>
              <view class="biz__stat">
                <text class="biz__stat-num">{{ biz.approvedCount ?? '—' }}</text>
                <text class="biz__stat-label">已通过</text>
              </view>
              <view class="biz__stat">
                <text class="biz__stat-num">{{ biz.arrivedCount ?? '—' }}</text>
                <text class="biz__stat-label">已到位</text>
              </view>
              <view class="biz__stat">
                <text class="biz__stat-num">{{ biz.registrationGap ?? '—' }}</text>
                <text class="biz__stat-label">还缺</text>
              </view>
            </view>
            <text v-if="biz.kind === 'HELP_WANTED'" class="biz__hint">报名状态：{{ registrationText }}</text>
            <text
              v-if="myRegistration?.status === 'CLOSED' && myRegistration.closeReason"
              class="biz__hint"
            >
              关闭原因：{{ myRegistration.closeReason }}
            </text>
            <text v-if="slotPolicyText" class="biz__hint biz__hint--policy">{{ slotPolicyText }}</text>
          </template>

          <view v-if="canSignup" class="biz__form">
            <textarea
              v-model="applicantNote"
              class="biz__textarea"
              :maxlength="1000"
              :disabled="acting"
              placeholder="补充年级、专业、技能等申请说明（供作者审核，最多 1000 字）"
              placeholder-class="biz__placeholder"
            />
            <text class="biz__form-hint">待审核不占名额，审核通过后才占名额</text>
          </view>

          <view class="biz__actions">
            <AppButton
              v-if="canSignup"
              size="normal"
              :loading="acting"
              text="立即报名"
              @click="signup"
            />
            <AppButton
              v-if="isAuthor && biz.kind === 'HELP_WANTED' && biz.appointmentId"
              type="secondary"
              text="管理报名"
              @click="manageRegistrations"
            />
            <AppButton
              v-if="canResolveHelp"
              type="secondary"
              :loading="acting"
              text="标记已解决"
              @click="resolveHelp"
            />
            <AppButton
              v-if="canResolveLost"
              type="secondary"
              :loading="acting"
              text="标记已找到"
              @click="lostFoundAction('RESOLVE')"
            />
            <AppButton
              v-if="canCloseLost"
              type="ghost"
              :loading="acting"
              text="关闭失物帖"
              @click="lostFoundAction('CLOSE')"
            />
          </view>
        </template>
      </view>

      <!-- 评论：createdAt DESC, id DESC，分页继续加载全部有效评论 -->
      <view class="comments">
        <view class="comments__head">
          <text class="comments__title">评论</text>
          <text class="comments__count">{{ post.commentCount ?? 0 }} 条</text>
        </view>

        <view v-if="commentsLoading && comments.length === 0" class="comments__loading">
          <text class="comments__hint">正在加载评论…</text>
        </view>
        <view v-else-if="commentsError && comments.length === 0" class="comments__error">
          <text class="comments__hint comments__hint--error">{{ commentsError }}</text>
          <text class="comments__retry" @tap="reloadComments">重试</text>
        </view>
        <view v-else-if="comments.length === 0" class="comments__empty">
          <text class="comments__hint">还没有评论，来说点什么吧</text>
        </view>
        <template v-else>
          <view v-for="comment in comments" :key="comment.id" class="comment">
            <Avatar :url="comment.author?.avatarUrl" :name="comment.author?.nickname" :size="64" />
            <view class="comment__body">
              <view class="comment__head">
                <text class="comment__author">{{ comment.author?.nickname || '用户' }}</text>
                <text class="comment__time">{{ formatCommentTime(comment.createdAt) }}</text>
              </view>
              <text v-if="comment.content" class="comment__content">{{ comment.content }}</text>
              <view v-if="comment.images && comment.images.length" class="comment__images">
                <image
                  v-for="(image, imageIndex) in comment.images"
                  :key="image.id"
                  class="comment__image"
                  :src="commentImageThumb(image)"
                  mode="aspectFill"
                  @tap.stop="previewCommentImage(comment, imageIndex)"
                />
              </view>
            </view>
          </view>
          <view class="comments__more">
            <text v-if="commentsLoading" class="comments__hint">正在加载更多评论…</text>
            <text v-else-if="commentsError" class="comments__retry" @tap="loadMoreComments">
              {{ commentsError }}，点击重试
            </text>
            <text v-else-if="commentsHasMore" class="comments__retry" @tap="loadMoreComments">加载更多评论</text>
            <text v-else class="comments__hint">没有更多评论了</text>
          </view>
        </template>

        <view class="comments__compose" @tap="openComment">
          <text class="comments__compose-text">写评论…</text>
        </view>
      </view>
    </view>

    <PostActionSheet
      :visible="sheetVisible"
      :mode="sheetMode"
      :post-id="post?.id ?? 0"
      :initial-rating="sheetRating"
      @update:visible="sheetVisible = $event"
      @comment-created="onCommentCreated"
      @rating-updated="onRatingUpdated"
    />
  </view>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import { onLoad } from '@dcloudio/uni-app'
import AppButton from '@/components/AppButton.vue'
import Avatar from '@/components/Avatar.vue'
import MediaPlaceholder from '@/components/MediaPlaceholder.vue'
import PostActionSheet from '@/components/PostActionSheet.vue'
import RatingSummary from '@/components/RatingSummary.vue'
import StatePanel from '@/components/StatePanel.vue'
import TagRow from '@/components/TagRow.vue'
import { postsApi } from '@/api/posts.ts'
import { listPostComments } from '@/api/interaction.ts'
import { likePost, unlikePost } from '@/api/campus.ts'
import { getMutualAidStatus, resolveHelpRequest, setLostFoundStatus } from '@/api/mutualAid.ts'
import type { LostFoundAction } from '@/api/mutualAid.ts'
import { getAppointment, getMyRegistration, registerAppointment } from '@/api/appointments.ts'
import { describeError, isNotFound } from '@/api/errors.ts'
import { authStore } from '@/stores/auth.ts'
import { formatDateTime, formatRelativeTime } from '@/utils/format.ts'
import { confirmAction, toastError, toastInfo, toastSuccess } from '@/utils/feedback.ts'
import { openRoute, requireLogin } from '@/utils/navigate.ts'
import { absoluteMediaUrl } from '@/config/env.ts'
import { markDetailChanged } from '@/utils/detailRefresh.ts'
import type {
  AppointmentView,
  Comment,
  CommentImage,
  MutualAidStatusView,
  PostDetail,
  PostRatingResult,
  RegistrationView,
} from '@/api/types.ts'

type DetailStatus = 'loading' | 'ready' | 'error' | 'notfound'

const post = ref<PostDetail | null>(null)
const status = ref<DetailStatus>('loading')
const errorMessage = ref('')
let currentPostId = 0
let requestToken = 0

/* 第三周业务面板：求助/缺人/失物共用 GET /mutual-aid/posts/{postId} 聚合状态 */
const biz = ref<MutualAidStatusView | null>(null)
const businessLoading = ref(false)
const businessError = ref('')
const myRegistration = ref<RegistrationView | null>(null)
const appointment = ref<AppointmentView | null>(null)
const applicantNote = ref('')
const acting = ref(false)

/* 评论与互动 */
const comments = ref<Comment[]>([])
const commentsPage = ref(0)
const commentsHasMore = ref(false)
const commentsLoading = ref(false)
const commentsError = ref('')
const sheetVisible = ref(false)
const sheetMode = ref<'comment' | 'rating'>('comment')
const sheetRating = ref<number | null>(null)
const likePending = ref(false)

const BUSINESS_TEXT: Record<string, string> = {
  OPEN: '报名中',
  FULL: '名额已满',
  DEADLINE_PASSED: '已截止',
  CLOSED: '已关闭',
  RESOLVED: '已解决',
  SCHEDULED: '预约未公开',
}

const REGISTRATION_TEXT: Record<string, string> = {
  PENDING: '待审核',
  APPROVED: '已通过',
  REJECTED: '未通过',
  CANCELLED: '已取消',
  CLOSED: '已关闭',
}

const showBusiness = computed(() => !!post.value?.kind && post.value.kind !== 'NORMAL')
const isAuthor = computed(() => !!biz.value && authStore.isLoggedIn && authStore.user?.id === biz.value.authorId)

const bizTitle = computed(() => {
  const kind = post.value?.kind
  if (kind === 'HELP') return '求助'
  if (kind === 'HELP_WANTED') return '缺人招募'
  if (kind === 'LOST_FOUND') return '失物招领'
  return '业务状态'
})

const bizStatusText = computed(() => {
  if (!biz.value) return ''
  // 第4周后端返回中文生效状态时以其为准；旧后端按内部枚举推导
  if (biz.value.statusText) return biz.value.statusText
  if (biz.value.kind === 'HELP') {
    return biz.value.helpStatus === 'RESOLVED' ? '已解决' : '未解决'
  }
  const value = biz.value.businessStatus
  return value ? BUSINESS_TEXT[value] || value : ''
})

/** 预约名额策略说明（M06 第4周 slotPolicyNotice；旧后端给固定文案兜底）。 */
const slotPolicyText = computed(() => {
  if (!biz.value || biz.value.kind !== 'HELP_WANTED') return ''
  const current = appointment.value
  if (current) {
    return current.slotPolicyNotice || current.registrationNotice || '审核通过后才占名额'
  }
  return '审核通过后才占名额'
})

const bizStatusClass = computed(() => {
  const text = bizStatusText.value
  if (text === '已解决' || text === '已关闭' || text === '已截止') return 'biz__status--done'
  if (text === '名额已满') return 'biz__status--full'
  return 'biz__status--open'
})

/** 卡片/详情顶部统一业务状态徽标。 */
const businessLabel = computed(() => {
  const current = post.value
  if (!current) return ''
  const kind = current.kind ?? 'NORMAL'
  if (kind === 'HELP' || kind === 'LOST_FOUND' || kind === 'HELP_WANTED') {
    const prefix = kind === 'HELP' ? '求助' : kind === 'LOST_FOUND' ? '失物' : '缺人'
    if (current.statusText) return `${prefix} · ${current.statusText}`
  }
  if (kind === 'HELP') return current.aidStatus === 'RESOLVED' ? '求助 · 已解决' : '求助 · 未解决'
  if (kind === 'LOST_FOUND') {
    const map: Record<string, string> = { OPEN: '失物 · 寻找中', RESOLVED: '失物 · 已找回', CLOSED: '失物 · 已关闭' }
    return map[current.businessStatus ?? ''] ?? '失物'
  }
  if (kind === 'HELP_WANTED') {
    const map: Record<string, string> = {
      OPEN: '缺人 · 招募中',
      FULL: '缺人 · 已满员',
      DEADLINE_PASSED: '缺人 · 已截止',
      CLOSED: '缺人 · 已关闭',
      ENDED: '缺人 · 已结束',
    }
    return map[current.businessStatus ?? ''] ?? '缺人'
  }
  return ''
})

const businessClass = computed(() => {
  const label = businessLabel.value
  if (label.includes('已解决') || label.includes('已关闭') || label.includes('已截止') || label.includes('已结束')) {
    return 'detail__business--done'
  }
  if (label.includes('已满员')) return 'detail__business--warn'
  return 'detail__business--open'
})

const registrationText = computed(() => {
  const record = myRegistration.value
  if (!record) return '未报名'
  return record.statusText || REGISTRATION_TEXT[record.status] || record.status
})

/** 可报名：开放中的缺人贴、非作者、且没有待审核/已通过的报名。 */
const canSignup = computed(() => {
  const current = biz.value
  if (!current || !current.appointmentId) return false
  if (current.kind !== 'HELP_WANTED' || current.businessStatus !== 'OPEN') return false
  if (isAuthor.value) return false
  const mine = myRegistration.value
  if (mine && (mine.status === 'PENDING' || mine.status === 'APPROVED')) return false
  return true
})

const canResolveHelp = computed(
  () => isAuthor.value && biz.value?.kind === 'HELP' && biz.value.helpStatus !== 'RESOLVED',
)

const canResolveLost = computed(
  () => isAuthor.value && biz.value?.kind === 'LOST_FOUND' && biz.value.businessStatus === 'OPEN',
)

const canCloseLost = computed(() => canResolveLost.value)

const authorName = computed(() => post.value?.author?.nickname || '匿名用户')
const timeText = computed(() => formatDateTime(post.value?.createdAt))
const bodyText = computed(() => (post.value?.text ?? '').trim())
const hasMedia = computed(
  () => Array.isArray(post.value?.media) && (post.value?.media.length ?? 0) > 0,
)
const likeCount = computed(() => post.value?.likeCount ?? 0)
const commentCount = computed(() => post.value?.commentCount ?? 0)

const ratingLabel = computed(() => {
  const rating = post.value?.rating
  if (!rating || rating.average === null || rating.average === undefined || rating.count <= 0) {
    return '暂无评分'
  }
  return `${Number(rating.average).toFixed(1)} 分 · ${rating.count} 人`
})

function formatCommentTime(input: string): string {
  const relative = formatRelativeTime(input)
  return relative || ''
}

function commentImageSrc(image: CommentImage): string {
  const raw = image.url || ''
  if (!raw) return ''
  return /^https?:\/\//i.test(raw) ? raw : absoluteMediaUrl(raw)
}

function commentImageThumb(image: CommentImage): string {
  const raw = image.thumbnailUrl || image.url || ''
  if (!raw) return ''
  return /^https?:\/\//i.test(raw) ? raw : absoluteMediaUrl(raw)
}

/** 评论图片只做大图预览，不跳作者或父帖。 */
function previewCommentImage(comment: Comment, index: number): void {
  const urls = (comment.images ?? []).map(commentImageSrc).filter(Boolean)
  if (urls.length === 0) return
  const current = urls[Math.min(Math.max(index, 0), urls.length - 1)]
  uni.previewImage({ urls, current })
}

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
  comments.value = []
  commentsPage.value = 0
  commentsHasMore.value = false
  commentsError.value = ''
  try {
    const result = await postsApi.detail(postId)
    if (token !== requestToken) return
    post.value = result
    status.value = 'ready'
    void loadBusiness(result)
    void loadComments(true)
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

async function loadComments(reset: boolean): Promise<void> {
  const current = post.value
  if (!current) return
  if (commentsLoading.value) return
  if (!reset && !commentsHasMore.value) return
  commentsLoading.value = true
  commentsError.value = ''
  const nextPage = reset ? 1 : commentsPage.value + 1
  try {
    const result = await listPostComments(current.id, { page: nextPage, pageSize: 10 })
    const incoming = Array.isArray(result.items) ? result.items : []
    if (reset) {
      comments.value = incoming
    } else {
      const known = new Set(comments.value.map((item) => item.id))
      comments.value = [...comments.value, ...incoming.filter((item) => !known.has(item.id))]
    }
    commentsPage.value = result.page ?? nextPage
    const total = typeof result.total === 'number' ? result.total : comments.value.length
    commentsHasMore.value = comments.value.length < total
  } catch (error) {
    commentsError.value = isNotFound(error) ? '动态不存在或已删除' : describeError(error)
  } finally {
    commentsLoading.value = false
  }
}

function reloadComments(): void {
  void loadComments(true)
}

function loadMoreComments(): void {
  if (commentsLoading.value) return
  void loadComments(false)
}

/** 拉取互助聚合状态；接口未合入时只提示，不影响详情正文展示。 */
async function loadBusiness(current: PostDetail): Promise<void> {
  if (!current.kind || current.kind === 'NORMAL') {
    biz.value = null
    return
  }
  businessLoading.value = true
  businessError.value = ''
  biz.value = null
  myRegistration.value = null
  appointment.value = null
  try {
    const result = await getMutualAidStatus(current.id)
    biz.value = result
    if (result.appointmentId) {
      try {
        appointment.value = await getAppointment(result.appointmentId)
      } catch (error) {
        if (!isNotFound(error)) throw error
        appointment.value = null
      }
    }
    if (authStore.isLoggedIn && result.appointmentId && result.kind === 'HELP_WANTED') {
      try {
        myRegistration.value = await getMyRegistration(result.appointmentId)
      } catch (error) {
        if (!isNotFound(error)) throw error
        myRegistration.value = null
      }
    }
  } catch (error) {
    businessError.value = isNotFound(error) ? '业务状态暂不可用，请稍后重试' : describeError(error)
  } finally {
    businessLoading.value = false
  }
}

/** 报名成功后刷新聚合状态与本人报名，不做本地乐观扣减。 */
async function signup(): Promise<void> {
  const appointmentId = biz.value?.appointmentId
  if (!appointmentId) return
  if (!requireLogin()) return
  const note = applicantNote.value.trim()
  if (Array.from(note).length > 1000) {
    toastError('申请说明最多 1000 个字符')
    return
  }
  acting.value = true
  try {
    await registerAppointment(appointmentId, note)
    applicantNote.value = ''
    toastSuccess('已提交报名，等待作者审核')
    if (post.value) await loadBusiness(post.value)
  } catch (error) {
    toastError(describeError(error))
  } finally {
    acting.value = false
  }
}

async function resolveHelp(): Promise<void> {
  if (!post.value) return
  if (!requireLogin()) return
  const confirmed = await confirmAction('标记后不能重新打开，若问题再次出现请发布新动态。', '标记已解决')
  if (!confirmed) return
  acting.value = true
  try {
    await resolveHelpRequest(post.value.id)
    toastSuccess('已标记为已解决')
    await loadBusiness(post.value)
    await refreshDetail()
  } catch (error) {
    toastError(describeError(error))
  } finally {
    acting.value = false
  }
}

async function lostFoundAction(action: LostFoundAction): Promise<void> {
  if (!post.value) return
  if (!requireLogin()) return
  const confirmed = await confirmAction(
    action === 'RESOLVE' ? '标记为已找到后不能重新打开。' : '关闭后不能重新打开。',
    action === 'RESOLVE' ? '标记已找到' : '关闭失物帖',
  )
  if (!confirmed) return
  acting.value = true
  try {
    await setLostFoundStatus(post.value.id, action)
    toastInfo(action === 'RESOLVE' ? '已标记为找到' : '已关闭')
    await loadBusiness(post.value)
    await refreshDetail()
  } catch (error) {
    toastError(describeError(error))
  } finally {
    acting.value = false
  }
}

/** 刷新详情摘要（点赞/评分/评论数由服务端权威返回），不重置评论分页。 */
async function refreshDetail(): Promise<void> {
  if (!post.value) return
  try {
    const latest = await postsApi.detail(post.value.id)
    post.value = { ...latest, commentCount: latest.commentCount ?? post.value.commentCount }
  } catch {
    // 刷新失败不覆盖当前内容
  }
}

async function toggleLike(): Promise<void> {
  if (!post.value || !requireLogin()) return
  if (likePending.value) return
  likePending.value = true
  const wasLiked = !!post.value.liked
  try {
    const result = wasLiked ? await unlikePost(post.value.id) : await likePost(post.value.id)
    if (post.value) {
      post.value.liked = result.active
      if (result.active !== wasLiked) {
        post.value.likeCount = Math.max(0, (post.value.likeCount ?? 0) + (result.active ? 1 : -1))
      }
    }
    markDetailChanged()
  } catch (error) {
    toastError(describeError(error))
  } finally {
    likePending.value = false
  }
}

function openRating(): void {
  if (!post.value) return
  if (!requireLogin()) return
  sheetMode.value = 'rating'
  sheetRating.value = post.value.myRating ?? null
  sheetVisible.value = true
}

function openComment(): void {
  if (!post.value) return
  if (!requireLogin()) return
  sheetMode.value = 'comment'
  sheetRating.value = post.value.myRating ?? null
  sheetVisible.value = true
}

function onRatingUpdated(result: PostRatingResult): void {
  if (!post.value) return
  post.value.rating = result.rating
  post.value.myRating = result.score
  markDetailChanged()
}

function onCommentCreated(comment: Comment): void {
  if (!post.value) return
  if (!comments.value.some((item) => item.id === comment.id)) {
    comments.value = [comment, ...comments.value]
  }
  post.value.commentCount = (post.value.commentCount ?? 0) + 1
  if (comments.value.length > 10) {
    commentsHasMore.value = true
  }
}

function openAuthor(): void {
  const authorId = post.value?.author?.id
  if (!authorId) return
  openRoute('author', { userId: authorId })
}

function manageRegistrations(): void {
  const appointmentId = biz.value?.appointmentId
  if (!appointmentId) return
  uni.navigateTo({ url: '/pages/my-registrations/index?appointmentId=' + appointmentId })
}

onLoad((query) => {
  const postId = parsePostId(query?.id ?? query?.postId)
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
.page {
  min-height: 100vh;
  max-width: 960px;
  margin: 0 auto;
  padding: 32rpx 32rpx calc(72rpx + env(safe-area-inset-bottom));
  background: var(--page-background);
}

.detail {
  padding: 32rpx;
  background-color: #ffffff;
  border-radius: 20rpx;
}

.detail__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16rpx;
}

.detail__author-wrap {
  display: flex;
  align-items: center;
  gap: 18rpx;
  min-width: 0;
}

.detail__head-main {
  display: flex;
  flex-direction: column;
  min-width: 0;
}

.detail__author {
  font-size: 32rpx;
  font-weight: 600;
  color: #15373a;
}

.detail__time {
  margin-top: 6rpx;
  font-size: 22rpx;
  color: #789091;
}

.detail__business {
  flex-shrink: 0;
  padding: 2rpx 14rpx;
  border-radius: 8rpx;
  font-size: 20rpx;
  line-height: 1.7;
}

.detail__business--open {
  color: #147b75;
  background: #e9f5f4;
}

.detail__business--warn {
  color: #b26a00;
  background: #fff6e6;
}

.detail__business--done {
  color: #536e70;
  background: #eef5f4;
}

.detail__text {
  display: block;
  margin-top: 28rpx;
  font-size: 30rpx;
  line-height: 1.75;
  color: #15373a;
  word-break: break-all;
}

.detail__text--muted {
  color: #a5b7b7;
}

.detail__media,
.detail__meta {
  margin-top: 20rpx;
}

.interactions {
  display: flex;
  align-items: center;
  gap: 20rpx;
  margin-top: 28rpx;
  padding: 18rpx 0;
  border-top: 1rpx solid #e8efee;
  border-bottom: 1rpx solid #e8efee;
}

.interaction {
  flex: 1;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 8rpx;
  padding: 10rpx 0;
  border-radius: 14rpx;
  background: #f7faf9;
  font-size: 24rpx;
  color: #536e70;
}

.interaction--active {
  color: var(--primary);
  background: var(--primary-soft);
}

.interaction__icon {
  font-size: 28rpx;
}

.rating-box {
  margin-top: 24rpx;
  padding: 24rpx;
  border-radius: 16rpx;
  background-color: #f7faf9;
}

.rating-box__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.rating-box__title {
  font-size: 26rpx;
  font-weight: 600;
  color: #15373a;
}

.rating-box__mine {
  font-size: 22rpx;
  color: var(--primary);
}

.rating-box__mine--none {
  color: #789091;
}

.biz {
  margin-top: 24rpx;
  padding: 26rpx;
  border: 1rpx solid #e8efee;
  border-radius: 20rpx;
  background: linear-gradient(180deg, #f7faf9, #f7faf9);
}

.biz__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.biz__title {
  font-size: 28rpx;
  font-weight: 700;
  color: #15373a;
}

.biz__status {
  padding: 4rpx 16rpx;
  border-radius: 999rpx;
  font-size: 21rpx;
}

.biz__status--open {
  color: #147b75;
  background: #e9f5f4;
}

.biz__status--full {
  color: #b26a00;
  background: #fff6e6;
}

.biz__status--done {
  color: #536e70;
  background: #eef5f4;
}

.biz__grid {
  display: flex;
  gap: 10rpx;
  margin-top: 22rpx;
}

.biz__stat {
  flex: 1;
  display: flex;
  flex-direction: column;
  align-items: center;
  padding: 16rpx 0;
  border-radius: 14rpx;
  background: #ffffff;
}

.biz__stat-num {
  font-size: 32rpx;
  font-weight: 700;
  color: #15373a;
}

.biz__stat-label {
  margin-top: 4rpx;
  font-size: 20rpx;
  color: #789091;
}

.biz__row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-top: 18rpx;
}

.biz__label {
  font-size: 24rpx;
  color: #536e70;
}

.biz__value {
  font-size: 26rpx;
  color: #15373a;
  font-weight: 600;
}

.biz__hint {
  display: block;
  margin-top: 16rpx;
  font-size: 22rpx;
  line-height: 1.6;
  color: #789091;
}

.biz__hint--warn {
  color: #b26a00;
}

.biz__hint--policy {
  color: #147b75;
}

.biz__form {
  margin-top: 18rpx;
}

.biz__textarea {
  box-sizing: border-box;
  width: 100%;
  min-height: 160rpx;
  padding: 18rpx 20rpx;
  border: 1rpx solid #e8efee;
  border-radius: 14rpx;
  background: #ffffff;
  font-size: 25rpx;
  line-height: 1.6;
  color: #15373a;
}

.biz__placeholder {
  color: #a5b7b7;
}

.biz__form-hint {
  display: block;
  margin-top: 8rpx;
  font-size: 21rpx;
  color: #789091;
}

.biz__actions {
  display: flex;
  flex-direction: column;
  gap: 16rpx;
  margin-top: 22rpx;
}

.comments {
  margin-top: 32rpx;
  padding-top: 24rpx;
  border-top: 1rpx solid #e8efee;
}

.comments__head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
}

.comments__title {
  font-size: 30rpx;
  font-weight: 700;
  color: #15373a;
}

.comments__count {
  font-size: 22rpx;
  color: #789091;
}

.comments__loading,
.comments__empty,
.comments__error {
  padding: 28rpx 0;
}

.comments__hint {
  font-size: 24rpx;
  color: #789091;
}

.comments__hint--error {
  color: var(--danger);
}

.comments__retry {
  font-size: 24rpx;
  color: var(--primary);
}

.comments__more {
  padding: 20rpx 0 0;
  text-align: center;
}

.comment {
  display: flex;
  gap: 16rpx;
  margin-top: 24rpx;
}

.comment__body {
  flex: 1;
  min-width: 0;
}

.comment__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12rpx;
}

.comment__author {
  font-size: 26rpx;
  font-weight: 600;
  color: #15373a;
}

.comment__time {
  flex-shrink: 0;
  font-size: 20rpx;
  color: #789091;
}

.comment__content {
  display: block;
  margin-top: 6rpx;
  font-size: 27rpx;
  line-height: 1.65;
  color: #315255;
  word-break: break-all;
}

.comment__images {
  display: flex;
  flex-wrap: wrap;
  gap: 10rpx;
  margin-top: 12rpx;
}

.comment__image {
  width: 150rpx;
  height: 150rpx;
  border-radius: 12rpx;
  background: #f1f5f4;
}

.comments__compose {
  margin-top: 24rpx;
  padding: 20rpx 24rpx;
  border-radius: 999rpx;
  background: #f7faf9;
  border: 1rpx solid #e8efee;
}

.comments__compose-text {
  font-size: 25rpx;
  color: #789091;
}
</style>
