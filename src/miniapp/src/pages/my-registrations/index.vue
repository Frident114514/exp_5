<template>
  <view class="page">
    <AppHeader eyebrow="活动与互助" title="我的预约与报名" description="管理收到的申请，查看自己的报名进度" />

    <view class="tabs">
      <view class="tabs__item" :class="{ 'tabs__item--active': activeTab === 'published' }" @tap="switchTab('published')">
        <text>我发布的</text>
      </view>
      <view class="tabs__item" :class="{ 'tabs__item--active': activeTab === 'participating' }" @tap="switchTab('participating')">
        <text>我参与的</text>
      </view>
    </view>

    <template v-if="activeTab === 'published'">
      <StatePanel v-if="status === 'loading'" variant="loading" description="正在加载我发布的预约…" />
      <StatePanel
        v-else-if="status === 'error'"
        variant="error"
        :description="errorMessage"
        action-text="重新加载"
        @action="reload"
      />
      <StatePanel
        v-else-if="items.length === 0"
        variant="empty"
        title="还没有发布预约"
        description="在发布动态时选择“缺人”或“失物”，即可创建预约。"
      />
      <view v-else class="list">
        <view v-for="item in items" :key="item.id" class="card" :class="{ 'card--expanded': expandedId === item.id }">
          <view class="card__head">
            <text class="card__kind">{{ kindText(item.kind) }}</text>
            <text v-if="item.visibilityStatus !== 'PUBLIC'" class="card__status card__status--done">{{ item.visibilityStatus === 'HIDDEN' ? '已隐藏' : '待公开' }}</text>
            <text v-else class="card__status" :class="statusClass(item)">{{ item.statusText || businessText(item.businessStatus) }}</text>
          </view>
          <text class="participation__text" @tap="openPublishedPost(item)">{{ item.postText || kindText(item.kind) + ' · ' + timeText(item.publishAt) }}</text>
          <text class="card__meta">
            名额 {{ item.capacity }} · 已通过 {{ item.approvedCount }} · 待审核 {{ item.pendingCount }} · 剩余
            {{ item.remainingCount }}
          </text>
          <text class="card__meta">截止 {{ timeText(item.deadline) }}</text>
          <text v-if="item.itemInventory" class="card__meta">物品库存 {{ item.itemInventory }}</text>
          <view class="card__links">
            <view class="card__button">
              <AppButton :disabled="item.visibilityStatus !== 'PUBLIC'" :text="item.visibilityStatus !== 'PUBLIC' ? '动态未公开' : item.kind === 'HELP_WANTED' ? '打开招募动态' : '打开失物动态'" @click="openPublishedPost(item)" />
            </view>
            <view class="card__button">
              <AppButton type="secondary" :text="expandedId === item.id ? '收起报名' : item.pendingCount ? '查看报名 · ' + item.pendingCount + ' 待审' : '查看报名'" @click="toggle(item)" />
            </view>
          </view>

          <view v-if="expandedId === item.id" class="regs">
            <text v-if="!regsLoading && !regsError && !regs.length" class="regs__hint">还没有人报名</text>
            <view v-for="reg in regs" :key="reg.id" class="reg">
              <view class="reg__main">
                <text class="reg__user">{{ userLabel(reg.applicantId) }}</text>
                <text class="reg__status">{{ registrationText(reg) }}</text>
                <text v-if="reg.applicantNote" class="reg__note">申请说明：{{ reg.applicantNote }}</text>
                <text v-if="conditionText(reg)" class="reg__note">{{ conditionText(reg) }}</text>
                <text v-if="reg.closeReason" class="reg__note">关闭原因：{{ reg.closeReason }}</text>
              </view>
              <view v-if="reg.status === 'PENDING'" class="reg__actions">
                <view class="reg__btn reg__btn--ok" @tap="review(item.id, reg.id, 'APPROVE')">通过</view>
                <view class="reg__btn reg__btn--no" @tap="review(item.id, reg.id, 'REJECT')">拒绝</view>
              </view>
            </view>
            <text v-if="regsLoading" class="regs__hint">正在加载报名…</text>
            <text v-else-if="regsError" class="card__link" @tap="loadRegistrations(item.id, regsPage + 1)">{{ regsError }} · 重试</text>
            <text v-else-if="regsHasMore" class="card__link" @tap="loadRegistrations(item.id, regsPage + 1)">查看更多报名 ›</text>
          </view>
        </view>

        <view class="footer">
          <text v-if="hasMore" class="footer__more" @tap="loadMore">{{ loadingMore ? '加载中…' : '加载更多' }}</text>
          <text v-else class="footer__done">没有更多了</text>
        </view>
      </view>
    </template>

    <template v-else>
      <StatePanel v-if="participationStatus === 'loading'" variant="loading" description="正在加载我参与的预约…" />
      <StatePanel
        v-else-if="participationStatus === 'error'"
        variant="error"
        :description="participationError"
        action-text="重新加载"
        @action="reload"
      />
      <StatePanel
        v-else-if="participations.length === 0"
        variant="empty"
        title="还没有参与记录"
        description="去广场看看同学发起的招募，报名后会在这里看到审核进度。"
      />
      <view v-else class="list">
        <view v-for="item in participations" :key="item.registration.id" class="card card--participation" @tap="openPost(item.appointment?.postId)">
          <view class="card__head">
            <text class="card__kind">{{ item.appointment ? kindText(item.appointment.kind) : '报名记录' }}</text>
            <text class="card__status" :class="registrationClass(item.registration)">{{ registrationText(item.registration) }}</text>
          </view>
          <text class="participation__text">{{ item.appointment ? item.postText || '图片或视频动态' : '原动态已不可见' }}</text>
          <text class="card__meta">报名于 {{ timeText(item.registration.createdAt) }}</text>
          <text v-if="item.appointment" class="card__meta">
            已通过 {{ item.appointment.approvedCount }} / {{ item.appointment.capacity }} 人 · {{ timeText(item.appointment.deadline) }} 截止
          </text>
          <text v-if="item.registration.closeReason" class="card__meta">{{ item.registration.closeReason }}</text>
          <text v-if="item.appointment" class="card__link card__link--primary">查看原动态 ›</text>
        </view>

        <view class="footer">
          <text v-if="participationHasMore" class="footer__more" @tap="loadParticipationMore">{{ loadingParticipationMore ? '加载中…' : '加载更多' }}</text>
          <text v-else class="footer__done">没有更多了</text>
        </view>
      </view>
    </template>
  </view>
</template>

<script setup lang="ts">
/**
 * 我的预约 · 维护人：M05
 *
 * 契约：M06 `appointments-module.md`（origin/m06-week3）
 *   GET   /appointments/mine                        作者自己的预约（含未公开）
 *   GET   /appointments/registrations/me            我的参与记录
 *   GET   /appointments/{id}/registrations?status   分页查看报名
 *   PATCH /appointments/{id}/registrations/{rid}    审核 APPROVE/REJECT
 *
 * 该分支尚未合入 main，页面会 404，属“待联调”；审核通过前后的名额校验由服务端负责，
 * 前端只在成功后刷新，不做本地加减。
 */
import { ref } from 'vue'
import { onLoad, onShow } from '@dcloudio/uni-app'
import AppButton from '@/components/AppButton.vue'
import AppHeader from '@/components/AppHeader.vue'
import StatePanel from '@/components/StatePanel.vue'
import {
  getAppointment,
  listMyAppointments,
  listMyRegistrations,
  listRegistrations,
  reviewRegistration,
} from '@/api/appointments.ts'
import type { RegistrationReviewAction } from '@/api/appointments.ts'
import { describeError } from '@/api/errors.ts'
import { getPublicProfile } from '@/api/profile.ts'
import type { AppointmentParticipationView, AppointmentView, RegistrationView } from '@/api/types.ts'
import { formatDateTime } from '@/utils/format.ts'
import { toastError, toastSuccess } from '@/utils/feedback.ts'
import { openRoute, requireLogin } from '@/utils/navigate.ts'
import { authStore } from '@/stores/auth.ts'

type LoadStatus = 'loading' | 'ready' | 'error'

const items = ref<AppointmentView[]>([])
const participations = ref<AppointmentParticipationView[]>([])
const activeTab = ref<'published' | 'participating'>('published')
const status = ref<LoadStatus>('loading')
const errorMessage = ref('')
const participationStatus = ref<LoadStatus>('ready')
const participationError = ref('')
const page = ref(1)
const hasMore = ref(false)
const participationPage = ref(1)
const participationHasMore = ref(false)
const loadingMore = ref(false)
const loadingParticipationMore = ref(false)
const expandedId = ref(0)
let requestedId = 0
let registrationRequest = 0
const regs = ref<RegistrationView[]>([])
const regsLoading = ref(false)
const regsPage = ref(0)
const regsHasMore = ref(false)
const regsError = ref('')
const actingId = ref(0)
const profileNames = ref<Record<number, string>>({})

function userLabel(userId: number): string {
  return profileNames.value[userId] || '报名用户'
}

/** 报名人昵称来自公开资料接口；读不到时退回“报名用户”。 */
async function resolveProfileNames(list: RegistrationView[]): Promise<void> {
  const unknown = Array.from(new Set(list.map((reg) => reg.applicantId))).filter(
    (id) => !profileNames.value[id],
  )
  for (const id of unknown) {
    try {
      const profile = await getPublicProfile(id)
      profileNames.value = { ...profileNames.value, [id]: profile.nickname }
    } catch {
      // 单个资料读取失败不影响报名列表
    }
  }
}

function openPost(postId?: number): void {
  if (postId) openRoute('detail', { postId })
}

function openPublishedPost(item: AppointmentView): void {
  if (item.visibilityStatus === 'PUBLIC') openPost(item.postId)
}

function kindText(kind: AppointmentView['kind']): string {
  return kind === 'HELP_WANTED' ? '缺人招募' : '失物招领'
}

function businessText(value: AppointmentView['businessStatus']): string {
  const map: Record<string, string> = {
    OPEN: '报名中',
    FULL: '名额已满',
    DEADLINE_PASSED: '已截止',
    CLOSED: '已关闭',
    RESOLVED: '已解决',
  }
  return map[value] || value
}

function statusClass(item: AppointmentView): string {
  if (item.businessStatus === 'OPEN') return 'card__status--open'
  if (item.businessStatus === 'FULL') return 'card__status--full'
  return 'card__status--done'
}

function registrationClass(reg: RegistrationView): string {
  if (reg.status === 'PENDING') return 'card__status--full'
  if (reg.status === 'APPROVED') return 'card__status--open'
  return 'card__status--done'
}

function registrationText(reg: RegistrationView): string {
  const map: Record<string, string> = {
    PENDING: '待审核',
    APPROVED: '已通过',
    REJECTED: '已拒绝',
    CANCELLED: '已取消',
    CLOSED: '已关闭',
  }
  return reg.statusText || map[reg.status] || reg.status
}

/** 作者审核时查看申请人提交时的条件快照（不得用修改后的条件取代）。 */
function conditionText(reg: RegistrationView): string {
  const conditions = reg.submittedConditions
  if (!conditions) return ''
  const parts: string[] = []
  if (conditions.allowedAccounts?.length) {
    parts.push('指定账号：' + conditions.allowedAccounts.join('、'))
  }
  if (conditions.allowedUserIds?.length) {
    parts.push('指定用户：' + conditions.allowedUserIds.join('、'))
  }
  if (conditions.conditionNote) {
    parts.push('条件说明：' + conditions.conditionNote)
  }
  return parts.join('；')
}

function timeText(value: string): string {
  return formatDateTime(value) || '—'
}

async function loadPage(target: number): Promise<void> {
  if (loadingMore.value || !requireLogin()) return
  loadingMore.value = true
  status.value = target === 1 ? 'loading' : status.value
  errorMessage.value = ''
  try {
    const result = await listMyAppointments({ page: target, pageSize: 10 })
    if (target === 1) {
      items.value = result.items
      const id = requestedId || expandedId.value
      if (id) {
        // 消息或动态详情可能指向较早的招募，单独读取并置顶，避免逐页寻找。
        let pinned = items.value.find(item => item.id === id)
        if (!pinned) {
          try {
            const detail = await getAppointment(id)
            if (detail.authorId === authStore.user?.id) pinned = detail
          } catch (error) {
            toastError(describeError(error))
          }
        }
        requestedId = 0
        expandedId.value = 0
        if (pinned) {
          items.value = [pinned, ...items.value.filter(item => item.id !== id)]
          toggle(pinned)
        }
      }
    } else {
      const seen = new Set(items.value.map(item => item.id))
      items.value.push(...result.items.filter(item => !seen.has(item.id)))
    }
    page.value = result.page
    hasMore.value = result.page * result.pageSize < result.total
    status.value = 'ready'
  } catch (error) {
    if (target > 1) return toastError(describeError(error))
    errorMessage.value = describeError(error)
    status.value = 'error'
  } finally {
    loadingMore.value = false
  }
}

function reload(): void {
  if (activeTab.value === 'published') void loadPage(1)
  else void loadParticipationPage(1)
}

function switchTab(next: 'published' | 'participating'): void {
  if (activeTab.value === next) return
  activeTab.value = next
  reload()
}

function loadMore(): void {
  if (!hasMore.value) return
  void loadPage(page.value + 1)
}

async function loadParticipationPage(target: number): Promise<void> {
  if (loadingParticipationMore.value || !requireLogin()) return
  loadingParticipationMore.value = true
  participationStatus.value = target === 1 ? 'loading' : participationStatus.value
  participationError.value = ''
  try {
    const result = await listMyRegistrations({ page: target, pageSize: 10 })
    const seen = new Set(participations.value.map(item => item.registration.id))
    participations.value = target === 1 ? result.items
      : participations.value.concat(result.items.filter(item => !seen.has(item.registration.id)))
    participationPage.value = result.page
    participationHasMore.value = result.page * result.pageSize < result.total
    participationStatus.value = 'ready'
  } catch (error) {
    if (target > 1) return toastError(describeError(error))
    participationError.value = describeError(error)
    participationStatus.value = 'error'
  } finally {
    loadingParticipationMore.value = false
  }
}

function loadParticipationMore(): void {
  if (!participationHasMore.value) return
  void loadParticipationPage(participationPage.value + 1)
}

function toggle(item: AppointmentView): void {
  registrationRequest++
  if (expandedId.value === item.id) {
    expandedId.value = 0
    regs.value = []
    return
  }
  expandedId.value = item.id
  regs.value = []
  regsPage.value = 0
  regsHasMore.value = false
  void loadRegistrations(item.id, 1)
}

async function loadRegistrations(id: number, target: number): Promise<void> {
  if (target > 1 && regsLoading.value) return
  const request = ++registrationRequest
  regsLoading.value = true
  regsError.value = ''
  try {
    const result = await listRegistrations(id, undefined, { page: target, pageSize: 10 })
    if (request !== registrationRequest) return
    regs.value = target === 1 ? result.items : regs.value.concat(result.items)
    regsPage.value = result.page
    regsHasMore.value = result.page * result.pageSize < result.total
    void resolveProfileNames(result.items)
  } catch (error) {
    if (request === registrationRequest) regsError.value = describeError(error)
  } finally {
    if (request === registrationRequest) regsLoading.value = false
  }
}

async function review(appointmentId: number, registrationId: number, action: RegistrationReviewAction): Promise<void> {
  if (actingId.value) return
  actingId.value = registrationId
  try {
    const updated = await reviewRegistration(appointmentId, registrationId, action)
    toastSuccess(action === 'APPROVE' ? '已通过报名' : '已拒绝报名')
    if (expandedId.value === appointmentId) {
      regs.value = regs.value.map(item => item.id === registrationId ? updated : item)
    }
    const latest = await getAppointment(appointmentId)
    items.value = items.value.map(item => item.id === appointmentId ? latest : item)
  } catch (error) {
    toastError(describeError(error))
  } finally {
    actingId.value = 0
  }
}

onLoad((query) => {
  const id = Number(query?.appointmentId)
  if (Number.isSafeInteger(id) && id > 0) requestedId = id
  if (query?.tab === 'participating') activeTab.value = 'participating'
})
onShow(reload)
</script>

<style scoped>
.page {
  min-height: 100vh;
  padding: 32rpx 32rpx calc(72rpx + env(safe-area-inset-bottom));
  background: var(--page-background);
}

.tabs {
  display: flex;
  gap: 12rpx;
  margin-bottom: 22rpx;
  padding: 8rpx;
  border-radius: 999rpx;
  background: #fff;
  box-shadow: 0 6rpx 22rpx rgba(27, 71, 71, 0.06);
}

.tabs__item {
  flex: 1;
  padding: 14rpx 0;
  border-radius: 999rpx;
  text-align: center;
  color: #536e70;
  font-size: 26rpx;
}

.tabs__item--active {
  color: #fff;
  font-weight: 700;
  background: var(--brand-gradient);
}

.list {
  display: flex;
  flex-direction: column;
  gap: 18rpx;
}

.card {
  padding: 28rpx;
  border: 1rpx solid var(--line);
  border-radius: 22rpx;
  background: #ffffff;
  box-shadow: 0 4rpx 18rpx rgba(27, 71, 71, 0.05);
}

.card--expanded { border-color: #9dd5c9; }

.card__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.card__kind {
  font-size: 30rpx;
  font-weight: 700;
  color: #15373a;
}

.card__status {
  padding: 4rpx 16rpx;
  border-radius: 999rpx;
  font-size: 21rpx;
}

.card__status--open {
  color: #147b75;
  background: #e9f5f4;
}

.card__status--full {
  color: #b26a00;
  background: #fff6e6;
}

.card__status--done {
  color: #536e70;
  background: #eef5f4;
}

.card__meta {
  display: block;
  margin-top: 14rpx;
  font-size: 23rpx;
  color: #536e70;
}

.card__link {
  display: inline-block;
  margin-top: 18rpx;
  font-size: 25rpx;
  color: var(--primary);
}

.card__links {
  display: flex;
  margin-top: 26rpx;
  gap: 16rpx;
}

.card__button { flex: 1; min-width: 0; }

.card__link--primary {
  font-weight: 700;
}

.participation__text {
  display: -webkit-box;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 2;
  word-break: break-all;
  overflow: hidden;
  margin-top: 18rpx;
  color: #15373a;
  font-size: 28rpx;
  font-weight: 600;
  line-height: 1.5;
}

.regs {
  margin-top: 20rpx;
  padding-top: 18rpx;
  border-top: 1rpx dashed #e8efee;
}

.regs__hint {
  font-size: 22rpx;
  color: #789091;
}

.reg {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 16rpx 0;
  border-bottom: 1rpx solid #f1f5f4;
}

.reg__main {
  display: flex;
  flex-direction: column;
  min-width: 0;
  overflow-wrap: anywhere;
}

.reg__user {
  font-size: 25rpx;
  color: #15373a;
}

.reg__status {
  margin-top: 4rpx;
  font-size: 21rpx;
  color: #789091;
}

.reg__note {
  display: block;
  margin-top: 6rpx;
  font-size: 21rpx;
  line-height: 1.5;
  color: #536e70;
  word-break: break-all;
}

.reg__actions {
  display: flex;
  flex-shrink: 0;
  gap: 12rpx;
}

.reg__btn {
  padding: 8rpx 22rpx;
  border-radius: 999rpx;
  font-size: 23rpx;
}

.reg__btn--ok {
  color: #ffffff;
  background: var(--brand-gradient);
}

.reg__btn--no {
  color: #c4323d;
  background: var(--primary-soft);
}

.footer {
  padding: 26rpx 0 10rpx;
  text-align: center;
}

.footer__more {
  font-size: 23rpx;
  color: var(--primary);
}

.footer__done {
  font-size: 22rpx;
  color: #a5b7b7;
}
</style>
