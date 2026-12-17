<template>
  <view class="page">
    <view class="head">
      <text class="head__title">我的预约与报名</text>
      <text class="head__hint">作者在这里审核报名；报名人可在动态详情里查看自己的报名状态</text>
    </view>

    <StatePanel v-if="status === 'loading'" variant="loading" description="正在加载我的预约…" />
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
      title="还没有预约"
      description="在发布动态时选择“缺人”或“失物”，再设置预约时间与名额"
    />

    <view v-else class="list">
      <view v-for="item in items" :key="item.id" class="card">
        <view class="card__head">
          <text class="card__kind">{{ kindText(item.kind) }}</text>
          <text class="card__status" :class="statusClass(item)">{{ item.statusText || businessText(item.businessStatus) }}</text>
        </view>
        <text class="card__meta">
          名额 {{ item.capacity }} · 已通过 {{ item.approvedCount }} · 待审核 {{ item.pendingCount }} · 剩余
          {{ item.remainingCount }}
        </text>
        <text class="card__meta">截止 {{ timeText(item.deadline) }}</text>
        <text v-if="item.itemInventory !== undefined" class="card__meta">物品库存 {{ item.itemInventory }}</text>
        <text class="card__link" @tap="openPost(item.postId)">查看对应动态 ›</text>

        <view class="card__actions">
          <AppButton
            size="normal"
            type="secondary"
            :text="expandedId === item.id ? '收起报名' : '查看报名'"
            @click="toggle(item)"
          />
        </view>

        <view v-if="expandedId === item.id" class="regs">
          <text v-if="regsLoading" class="regs__hint">正在加载报名…</text>
          <text v-else-if="regs.length === 0" class="regs__hint">还没有人报名</text>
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
        </view>
      </view>

      <view class="footer">
        <text v-if="hasMore" class="footer__more" @tap="loadMore">加载更多</text>
        <text v-else class="footer__done">没有更多了</text>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
/**
 * 我的预约 · 维护人：M05
 *
 * 契约：M06 `appointments-module.md`（origin/m06-week3）
 *   GET   /appointments/mine                        作者自己的预约（含未公开）
 *   GET   /appointments/{id}/registrations?status   分页查看报名
 *   PATCH /appointments/{id}/registrations/{rid}    审核 APPROVE/REJECT
 *
 * 该分支尚未合入 main，页面会 404，属“待联调”；审核通过前后的名额校验由服务端负责，
 * 前端只在成功后刷新，不做本地加减。
 */
import { ref } from 'vue'
import { onLoad } from '@dcloudio/uni-app'
import AppButton from '@/components/AppButton.vue'
import StatePanel from '@/components/StatePanel.vue'
import {
  listMyAppointments,
  listRegistrations,
  reviewRegistration,
} from '@/api/appointments.ts'
import type { RegistrationReviewAction } from '@/api/appointments.ts'
import { describeError } from '@/api/errors.ts'
import { getPublicProfile } from '@/api/profile.ts'
import type { AppointmentView, RegistrationView } from '@/api/types.ts'
import { formatDateTime } from '@/utils/format.ts'
import { toastError, toastSuccess } from '@/utils/feedback.ts'
import { requireLogin } from '@/utils/navigate.ts'

type LoadStatus = 'loading' | 'ready' | 'error'

const items = ref<AppointmentView[]>([])
const status = ref<LoadStatus>('loading')
const errorMessage = ref('')
const page = ref(1)
const hasMore = ref(false)
const expandedId = ref(0)
const regs = ref<RegistrationView[]>([])
const regsLoading = ref(false)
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

function openPost(postId: number): void {
  if (!postId) return
  uni.navigateTo({ url: '/pages/detail/index?id=' + postId })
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
  if (!requireLogin()) return
  status.value = target === 1 ? 'loading' : status.value
  errorMessage.value = ''
  try {
    const result = await listMyAppointments({ page: target, pageSize: 10 })
    items.value = target === 1 ? result.items : items.value.concat(result.items)
    page.value = result.page
    hasMore.value = result.page * result.pageSize < result.total
    status.value = 'ready'
  } catch (error) {
    errorMessage.value = describeError(error)
    status.value = 'error'
  }
}

function reload(): void {
  void loadPage(1)
}

function loadMore(): void {
  if (!hasMore.value) return
  void loadPage(page.value + 1)
}

async function toggle(item: AppointmentView): Promise<void> {
  if (expandedId.value === item.id) {
    expandedId.value = 0
    regs.value = []
    return
  }
  expandedId.value = item.id
  regs.value = []
  regsLoading.value = true
  try {
    const result = await listRegistrations(item.id, 'PENDING', { page: 1, pageSize: 50 })
    regs.value = result.items
    void resolveProfileNames(regs.value)
  } catch (error) {
    toastError(describeError(error))
  } finally {
    regsLoading.value = false
  }
}

async function review(appointmentId: number, registrationId: number, action: RegistrationReviewAction): Promise<void> {
  if (actingId.value) return
  actingId.value = registrationId
  try {
    await reviewRegistration(appointmentId, registrationId, action)
    toastSuccess(action === 'APPROVE' ? '已通过报名' : '已拒绝报名')
    const target = items.value.find((item) => item.id === appointmentId)
    if (target && expandedId.value === appointmentId) {
      const result = await listRegistrations(appointmentId, 'PENDING', { page: 1, pageSize: 50 })
      regs.value = result.items
      void resolveProfileNames(regs.value)
      await loadPage(1)
    }
  } catch (error) {
    toastError(describeError(error))
  } finally {
    actingId.value = 0
  }
}

onLoad((query) => {
  void loadPage(1).then(() => {
    const raw = Number(query?.appointmentId)
    if (Number.isInteger(raw) && raw > 0) {
      const target = items.value.find((item) => item.id === raw)
      if (target) void toggle(target)
    }
  })
})
</script>

<style scoped>
.page {
  min-height: 100vh;
  padding: 28rpx;
  background: #fff7fa;
}

.head {
  display: flex;
  flex-direction: column;
  padding: 4rpx 6rpx 24rpx;
}

.head__title {
  font-size: 40rpx;
  font-weight: 700;
  color: #1b2130;
}

.head__hint {
  margin-top: 10rpx;
  font-size: 22rpx;
  color: #8a93a5;
  line-height: 1.6;
}

.list {
  display: flex;
  flex-direction: column;
  gap: 18rpx;
}

.card {
  padding: 28rpx;
  border-radius: 22rpx;
  background: #ffffff;
  box-shadow: 0 4rpx 18rpx rgba(28, 44, 76, 0.05);
}

.card__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.card__kind {
  font-size: 30rpx;
  font-weight: 700;
  color: #1b2334;
}

.card__status {
  padding: 4rpx 16rpx;
  border-radius: 999rpx;
  font-size: 21rpx;
}

.card__status--open {
  color: #0f7a9c;
  background: #e5f5fb;
}

.card__status--full {
  color: #b26a00;
  background: #fff4e0;
}

.card__status--done {
  color: #7b8496;
  background: #eef0f4;
}

.card__meta {
  display: block;
  margin-top: 14rpx;
  font-size: 23rpx;
  color: #6b7688;
}

.card__link {
  display: inline-block;
  margin-top: 10rpx;
  font-size: 22rpx;
  color: #e75480;
}

.card__actions {
  margin-top: 20rpx;
}

.regs {
  margin-top: 20rpx;
  padding-top: 18rpx;
  border-top: 1rpx dashed #e6ebf5;
}

.regs__hint {
  font-size: 22rpx;
  color: #9aa2b1;
}

.reg {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 16rpx 0;
  border-bottom: 1rpx solid #f4f6fa;
}

.reg__main {
  display: flex;
  flex-direction: column;
}

.reg__user {
  font-size: 25rpx;
  color: #2a3245;
}

.reg__status {
  margin-top: 4rpx;
  font-size: 21rpx;
  color: #9aa2b1;
}

.reg__note {
  display: block;
  margin-top: 6rpx;
  font-size: 21rpx;
  line-height: 1.5;
  color: #7b8496;
  word-break: break-all;
}

.reg__actions {
  display: flex;
  gap: 12rpx;
}

.reg__btn {
  padding: 8rpx 22rpx;
  border-radius: 999rpx;
  font-size: 23rpx;
}

.reg__btn--ok {
  color: #ffffff;
  background: #2f9e6b;
}

.reg__btn--no {
  color: #c4323d;
  background: #ffecee;
}

.footer {
  padding: 26rpx 0 10rpx;
  text-align: center;
}

.footer__more {
  font-size: 23rpx;
  color: #e75480;
}

.footer__done {
  font-size: 22rpx;
  color: #a0a7b6;
}
</style>
