<script setup lang="ts">
/**
 * 好友申请页 · 维护人：M05（第二周）
 *
 * 依赖：GET /friend-requests、PUT /friend-requests/{id}（M01）。
 * 只列 PENDING 申请；接收人可接受/拒绝，处理中禁用对应行按钮，处理成功后从列表移除并提示。
 * 已处理或已取消的申请服务端返回 409，这里按错误提示并刷新列表。
 */
import { onShow } from '@dcloudio/uni-app'
import { computed, ref } from 'vue'
import AppButton from '@/components/AppButton.vue'
import AppHeader from '@/components/AppHeader.vue'
import StateView from '@/components/StateView.vue'
import { describeError } from '@/api/errors'
import { isApiError } from '@/api/http'
import {
  handleFriendRequest,
  listFriendRequests,
  type FriendRequestAction,
  type FriendRequestView,
} from '@/api/friends'
import { authStore } from '@/stores/auth'
import { pendingFriendRequestCount, setFriendCount } from '@/stores/notificationBadge'
import { toastError, toastSuccess } from '@/utils/feedback'
import { openRoute, redirectToLogin } from '@/utils/navigate'

const requests = ref<FriendRequestView[]>([])
const loading = ref(true)
const loadError = ref('')
const handlingId = ref<number | null>(null)

const status = computed<'loading' | 'error' | 'empty' | 'ready'>(() => {
  if (loading.value) return 'loading'
  if (loadError.value) return 'error'
  if (requests.value.length === 0) return 'empty'
  return 'ready'
})

async function load(): Promise<void> {
  if (!authStore.isLoggedIn) {
    redirectToLogin()
    return
  }
  loading.value = true
  loadError.value = ''
  try {
    const result = await listFriendRequests('incoming', { page: 1, pageSize: 20 })
    requests.value = result.items ?? []
    setFriendCount(result.total)
  } catch (error) {
    if (!authStore.isLoggedIn) {
      return
    }
    loadError.value = describeError(error)
  } finally {
    loading.value = false
  }
}

onShow(() => {
  void load()
})

async function handle(request: FriendRequestView, action: FriendRequestAction): Promise<void> {
  if (handlingId.value !== null) {
    return
  }
  handlingId.value = request.id
  try {
    await handleFriendRequest(request.id, action)
    requests.value = requests.value.filter((item) => item.id !== request.id)
    setFriendCount(Math.max(0, pendingFriendRequestCount.value - 1))
    toastSuccess(action === 'ACCEPT' ? '已添加好友' : '已拒绝申请')
  } catch (error) {
    if (!authStore.isLoggedIn) {
      return
    }
    toastError(describeError(error))
    // 409（已被处理/取消）时刷新列表，避免界面停留在过期数据上。
    if (isApiError(error) && error.status === 409) {
      await load()
    }
  } finally {
    handlingId.value = null
  }
}

function goFriends(): void {
  openRoute('friends', {}, { replace: true })
}
</script>

<template>
  <view class="page">
    <AppHeader
    eyebrow="校园连接"
    title="好友申请"
    description="看看谁想与你建立连接，接受后即可互相查看好友动态。"
  />
  <view class="section">
      <view class="actions">
        <AppButton type="ghost" :block="false" @click="goFriends">好友列表</AppButton>
      </view>
    </view>

    <view class="section section--flush">
      <StateView
        :status="status"
        :description="loadError"
        :title="status === 'empty' ? '暂无待处理申请' : ''"
        retry-text="重新加载"
        @retry="load"
      >
        <view class="list">
          <view v-for="item in requests" :key="item.id" class="request">
            <view class="request__main">
              <text class="request__name">{{ item.requester.nickname }}</text>
              <text class="request__account">账号：{{ item.requester.account }}</text>
              <text class="request__time">{{ item.createdAt }}</text>
            </view>
            <view class="request__actions">
              <AppButton
                type="primary"
                :block="false"
                :loading="handlingId === item.id"
                @click="handle(item, 'ACCEPT')"
              >
                接受
              </AppButton>
              <AppButton
                type="ghost"
                :block="false"
                :disabled="handlingId === item.id"
                @click="handle(item, 'REJECT')"
              >
                拒绝
              </AppButton>
            </view>
          </view>
        </view>
      </StateView>
    </view>
  </view>
</template>

<style lang="scss" scoped>
.actions {
  display: flex;
  gap: $space-sm;
  margin-top: $space-md;
}

.list {
  display: flex;
  flex-direction: column;
}

.request {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: $space-sm;
  padding: $space-md;
  border-bottom: 1px solid $divider-color;

  &:last-child {
    border-bottom: none;
  }

  &__main {
    display: flex;
    flex-direction: column;
    gap: 4rpx;
    min-width: 0;
  }

  &__name {
    font-size: $font-size-subtitle;
    font-weight: $font-weight-medium;
    color: $text-primary;
  }

  &__account,
  &__time {
    font-size: $font-size-caption;
    color: $text-tertiary;
  }

  &__actions {
    display: flex;
    gap: $space-xs;
  }
}
</style>
