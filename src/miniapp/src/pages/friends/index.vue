<script setup lang="ts">
/**
 * 好友列表页 · 维护人：M05（第二周）
 *
 * 依赖：GET /friends、DELETE /friends/{userId}（M01，见 m01-social-statistics.md）。
 * 状态：首次加载 / 空 / 失败可重试 / 正常；支持分页加载与解除好友后刷新。
 * 未登录进入时引导登录并回到本页。
 */
import { onReachBottom, onShow } from '@dcloudio/uni-app'
import { computed, ref } from 'vue'
import AppButton from '@/components/AppButton.vue'
import StateView from '@/components/StateView.vue'
import { isApiError } from '@/api/http'
import { listFriends, removeFriend, type FriendUser } from '@/api/friends'
import { ROUTES } from '@/config/routes'
import { authStore } from '@/stores/auth'
import { confirmAction, toastError, toastSuccess } from '@/utils/feedback'
import { openRoute, redirectToLogin } from '@/utils/navigate'

const PAGE_SIZE = 10

const friends = ref<FriendUser[]>([])
const page = ref(1)
const total = ref(0)
const loading = ref(true)
const loadingMore = ref(false)
const loadError = ref('')
const removingId = ref<number | null>(null)

const hasMore = computed(() => friends.value.length < total.value)
const status = computed<'loading' | 'error' | 'empty' | 'ready'>(() => {
  if (loading.value) return 'loading'
  if (loadError.value) return 'error'
  if (friends.value.length === 0) return 'empty'
  return 'ready'
})

async function load(reset = false): Promise<void> {
  if (!authStore.isLoggedIn) {
    redirectToLogin()
    return
  }
  if (reset) {
    page.value = 1
    friends.value = []
    loading.value = true
  }
  loadError.value = ''
  try {
    const result = await listFriends({ page: page.value, pageSize: PAGE_SIZE })
    const items = result.items ?? []
    friends.value = reset ? items : [...friends.value, ...items]
    total.value = result.total ?? friends.value.length
  } catch (error) {
    if (!authStore.isLoggedIn) {
      return
    }
    loadError.value = isApiError(error) ? error.message : '加载好友失败，请稍后重试'
  } finally {
    loading.value = false
    loadingMore.value = false
  }
}

async function loadMore(): Promise<void> {
  if (loading.value || loadingMore.value || !hasMore.value) {
    return
  }
  loadingMore.value = true
  page.value += 1
  await load()
}

onShow(() => {
  void load(true)
})

onReachBottom(() => {
  void loadMore()
})

async function onRemove(friend: FriendUser): Promise<void> {
  const confirmed = await confirmAction(`解除与「${friend.nickname}」的好友关系？解除后可重新申请。`, '解除好友')
  if (!confirmed) {
    return
  }
  removingId.value = friend.id
  try {
    await removeFriend(friend.id)
    friends.value = friends.value.filter((item) => item.id !== friend.id)
    total.value = Math.max(0, total.value - 1)
    toastSuccess('已解除好友')
  } catch (error) {
    if (!authStore.isLoggedIn) {
      return
    }
    toastError(isApiError(error) ? error.message : '解除失败，请稍后重试')
  } finally {
    removingId.value = null
  }
}

function goSearch(): void {
  // 用替换而非压栈：避免好友→搜索→申请→好友反复叠加同一页面
  openRoute('userSearch', {}, { replace: true })
}

function goRequests(): void {
  openRoute('friendRequests', {}, { replace: true })
}
</script>

<template>
  <view class="page">
    <view class="section">
      <view class="row">
        <text class="section__title">我的好友</text>
        <text class="text-caption">共 {{ total }} 人</text>
      </view>
      <view class="actions">
        <AppButton type="secondary" :block="false" @click="goSearch">搜索加好友</AppButton>
        <AppButton type="ghost" :block="false" @click="goRequests">好友申请</AppButton>
      </view>
    </view>

    <view class="section section--flush">
      <StateView
        :status="status"
        :description="loadError"
        :title="status === 'empty' ? '还没有好友' : ''"
        retry-text="重新加载"
        @retry="load(true)"
      >
        <view class="list">
          <view v-for="friend in friends" :key="friend.id" class="friend">
            <view class="friend__main">
              <text class="friend__name">{{ friend.nickname }}</text>
              <text class="friend__account">账号：{{ friend.account }}</text>
            </view>
            <AppButton
              type="ghost"
              size="normal"
              :block="false"
              :loading="removingId === friend.id"
              @click="onRemove(friend)"
            >
              解除
            </AppButton>
          </view>
        </view>
        <view v-if="hasMore" class="more">
          <AppButton type="ghost" :loading="loadingMore" @click="loadMore">
            {{ loadingMore ? '加载中…' : '加载更多' }}
          </AppButton>
        </view>
      </StateView>
    </view>

    <view v-if="status === 'empty'" class="section">
      <text class="section__desc">
        好友功能需要两个真实账号：先用「搜索加好友」找到对方，发出申请后由对方在「好友申请」里接受。
      </text>
      <view class="actions">
        <AppButton type="primary" @click="goSearch">去搜索用户</AppButton>
      </view>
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

.friend {
  @include flex-between;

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

  &__account {
    font-size: $font-size-caption;
    color: $text-tertiary;
  }
}

.more {
  padding: $space-md;
}
</style>
