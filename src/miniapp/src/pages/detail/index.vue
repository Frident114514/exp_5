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
          <text class="summary__tag">后续阶段开放</text>
        </view>
        <RatingSummary :rating="post.rating" show-hint />
        <text class="summary__hint">评分与评论功能将在后续阶段实现，本页仅展示已有统计</text>
      </view>

      <view class="detail-like">
        <AppButton :type="liked ? 'secondary' : 'primary'" :text="liked ? '取消点赞' : '点赞'" @click="toggleLike" />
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
          </template>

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

      <view class="detail__footer">
        <text class="detail__footer-text">内容由 {{ authorName }} 发布</text>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import { onLoad } from '@dcloudio/uni-app'
import AppButton from '@/components/AppButton.vue'
import MediaPlaceholder from '@/components/MediaPlaceholder.vue'
import RatingSummary from '@/components/RatingSummary.vue'
import StatePanel from '@/components/StatePanel.vue'
import TagRow from '@/components/TagRow.vue'
import { postsApi } from '@/api/posts.ts'
import { getMutualAidStatus, resolveHelpRequest, setLostFoundStatus } from '@/api/mutualAid.ts'
import type { LostFoundAction } from '@/api/mutualAid.ts'
import { getMyRegistration, registerAppointment } from '@/api/appointments.ts'
import { likePost, unlikePost } from '@/api/campus.ts'
import { describeError, isNotFound } from '@/api/errors.ts'
import { authStore } from '@/stores/auth.ts'
import { formatDateTime } from '@/utils/format.ts'
import { confirmAction, toastError, toastInfo, toastSuccess } from '@/utils/feedback.ts'
import { requireLogin } from '@/utils/navigate.ts'
import type { MutualAidStatusView, PostDetail, RegistrationView } from '@/api/types.ts'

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
const liked = ref(false)
const acting = ref(false)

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
  if (biz.value.kind === 'HELP') {
    return biz.value.helpStatus === 'RESOLVED' ? '已解决' : '未解决'
  }
  const status = biz.value.businessStatus
  return status ? BUSINESS_TEXT[status] || status : ''
})

const bizStatusClass = computed(() => {
  const text = bizStatusText.value
  if (text === '已解决' || text === '已关闭' || text === '已截止') return 'biz__status--done'
  if (text === '名额已满') return 'biz__status--full'
  return 'biz__status--open'
})

const registrationText = computed(() => {
  const record = myRegistration.value
  return record ? REGISTRATION_TEXT[record.status] || record.status : '未报名'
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
const avatarText = computed(() => Array.from(authorName.value)[0] || '?')
const timeText = computed(() => formatDateTime(post.value?.createdAt))
const bodyText = computed(() => (post.value?.text ?? '').trim())
const hasMedia = computed(
  () => Array.isArray(post.value?.media) && (post.value?.media.length ?? 0) > 0,
)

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
    void loadBusiness(result)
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

/** 拉取互助聚合状态；接口未合入 main 时只提示，不影响详情正文展示。 */
async function loadBusiness(current: PostDetail): Promise<void> {
  if (!current.kind || current.kind === 'NORMAL') {
    biz.value = null
    return
  }
  businessLoading.value = true
  businessError.value = ''
  biz.value = null
  myRegistration.value = null
  try {
    const result = await getMutualAidStatus(current.id)
    biz.value = result
    if (authStore.isLoggedIn && result.appointmentId && result.kind === 'HELP_WANTED') {
      try {
        myRegistration.value = await getMyRegistration(result.appointmentId)
      } catch (error) {
        if (!isNotFound(error)) throw error
        myRegistration.value = null
      }
    }
  } catch (error) {
    businessError.value = isNotFound(error)
      ? '业务状态接口尚未合入 main（M07 分支），报名与状态操作待联调'
      : describeError(error)
  } finally {
    businessLoading.value = false
  }
}

/** 报名成功后刷新聚合状态与本人报名，不做本地乐观扣减。 */
async function signup(): Promise<void> {
  const appointmentId = biz.value?.appointmentId
  if (!appointmentId) return
  if (!requireLogin()) return
  acting.value = true
  try {
    await registerAppointment(appointmentId)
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
  } catch (error) {
    toastError(describeError(error))
  } finally {
    acting.value = false
  }
}

async function toggleLike(): Promise<void> {
  if (!post.value || !requireLogin()) return
  try {
    const result = liked.value ? await unlikePost(post.value.id) : await likePost(post.value.id)
    liked.value = result.active
    toastSuccess(result.active ? '已点赞' : '已取消点赞')
  } catch (error) {
    toastError(describeError(error))
  }
}

function manageRegistrations(): void {
  const appointmentId = biz.value?.appointmentId
  if (!appointmentId) return
  uni.navigateTo({ url: '/pages/my-registrations/index?appointmentId=' + appointmentId })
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
  background-color: #ffe9f2;
  color: #e75480;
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

.summary__hint {
  display: block;
  margin-top: 14rpx;
  font-size: 22rpx;
  line-height: 1.6;
  color: #a0a7b6;
}

.biz {
  margin-top: 24rpx;
  padding: 26rpx;
  border: 1rpx solid #e6ebf5;
  border-radius: 20rpx;
  background: linear-gradient(180deg, #fbfcff, #f7f9fe);
}

.biz__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.biz__title {
  font-size: 28rpx;
  font-weight: 700;
  color: #1b2334;
}

.biz__status {
  padding: 4rpx 16rpx;
  border-radius: 999rpx;
  font-size: 21rpx;
}

.biz__status--open {
  color: #0f7a9c;
  background: #e5f5fb;
}

.biz__status--full {
  color: #b26a00;
  background: #fff4e0;
}

.biz__status--done {
  color: #7b8496;
  background: #eef0f4;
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
  color: #2a3245;
}

.biz__stat-label {
  margin-top: 4rpx;
  font-size: 20rpx;
  color: #9aa2b1;
}

.biz__row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-top: 18rpx;
}

.biz__label {
  font-size: 24rpx;
  color: #7b8496;
}

.biz__value {
  font-size: 26rpx;
  color: #2a3245;
  font-weight: 600;
}

.biz__hint {
  display: block;
  margin-top: 16rpx;
  font-size: 22rpx;
  line-height: 1.6;
  color: #8a93a5;
}

.biz__hint--warn {
  color: #b26a00;
}

.biz__actions {
  display: flex;
  flex-direction: column;
  gap: 16rpx;
  margin-top: 22rpx;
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
