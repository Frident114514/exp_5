<script setup lang="ts">
/**
 * 搜索用户页 · 维护人：M05（第二周）
 *
 * 依赖：GET /users/search、POST /friend-requests（M01）。
 * 按账号或昵称的字面子串搜索，结果带 relationship：
 *   NONE → 可加好友；PENDING_SENT → 已申请；PENDING_RECEIVED → 去处理；FRIEND → 已是好友。
 * 空关键词不发请求；无结果、失败、加好友失败都有明确状态。
 */
import { computed, ref } from 'vue'
import AppButton from '@/components/AppButton.vue'
import FormField from '@/components/FormField.vue'
import StateView from '@/components/StateView.vue'
import { isApiError } from '@/api/http'
import { searchUsers, sendFriendRequest, type SearchUserItem } from '@/api/friends'
import { authStore } from '@/stores/auth'
import { toastError, toastSuccess } from '@/utils/feedback'
import { openRoute, redirectToLogin } from '@/utils/navigate'

const keyword = ref('')
const inputError = ref('')
const results = ref<SearchUserItem[]>([])
const searching = ref(false)
const searched = ref(false)
const loadError = ref('')
const sendingId = ref<number | null>(null)

const status = computed<'loading' | 'error' | 'empty' | 'ready'>(() => {
  if (searching.value) return 'loading'
  if (loadError.value) return 'error'
  if (searched.value && results.value.length === 0) return 'empty'
  return 'ready'
})

const RELATION_TEXT: Record<SearchUserItem['relationship'], string> = {
  NONE: '',
  PENDING_SENT: '已申请',
  PENDING_RECEIVED: '待你处理',
  FRIEND: '已是好友',
}

async function doSearch(): Promise<void> {
  inputError.value = ''
  loadError.value = ''
  const text = keyword.value.trim()
  if (text.length === 0) {
    inputError.value = '请输入账号或昵称'
    return
  }
  if (!authStore.isLoggedIn) {
    redirectToLogin()
    return
  }
  searching.value = true
  try {
    const result = await searchUsers(text, { page: 1, pageSize: 20 })
    results.value = result.items ?? []
    searched.value = true
  } catch (error) {
    if (!authStore.isLoggedIn) {
      return
    }
    loadError.value = isApiError(error) ? error.message : '搜索失败，请稍后重试'
  } finally {
    searching.value = false
  }
}

async function addFriend(item: SearchUserItem): Promise<void> {
  if (sendingId.value !== null) {
    return
  }
  sendingId.value = item.id
  try {
    const request = await sendFriendRequest(item.id)
    results.value = results.value.map((row) =>
      row.id === item.id ? { ...row, relationship: 'PENDING_SENT', requestId: request.id } : row
    )
    toastSuccess('好友申请已发送')
  } catch (error) {
    if (!authStore.isLoggedIn) {
      return
    }
    toastError(isApiError(error) ? error.message : '发送申请失败，请稍后重试')
  } finally {
    sendingId.value = null
  }
}

function goRequests(): void {
  openRoute('friendRequests', {}, { replace: true })
}

function goFriends(): void {
  openRoute('friends', {}, { replace: true })
}
</script>

<template>
  <view class="page">
    <view class="section">
      <text class="section__title">搜索用户</text>
      <text class="section__desc">按账号或昵称的字面子串搜索，不支持模糊拼音；不会搜到本人、管理员和已禁用用户。</text>
      <view class="search">
        <FormField
          v-model="keyword"
          placeholder="输入账号或昵称"
          :maxlength="64"
          :error="inputError"
          @update:model-value="inputError = ''"
          @confirm="doSearch"
        />
        <AppButton type="primary" :block="false" :loading="searching" @click="doSearch">搜索</AppButton>
      </view>
      <view class="actions">
        <AppButton type="ghost" :block="false" @click="goRequests">好友申请</AppButton>
        <AppButton type="ghost" :block="false" @click="goFriends">好友列表</AppButton>
      </view>
    </view>

    <view class="section section--flush">
      <StateView
        :status="status"
        :description="loadError || (status === 'empty' ? '没有匹配的用户，换个关键词试试。' : '')"
        :title="status === 'empty' ? '没有找到用户' : ''"
        retry-text="重新搜索"
        @retry="doSearch"
      >
        <view v-if="!searched" class="hint">
          <text class="text-caption">输入账号或昵称后点「搜索」。</text>
        </view>
        <view v-else class="list">
          <view v-for="item in results" :key="item.id" class="user">
            <view class="user__main">
              <text class="user__name">{{ item.nickname }}</text>
              <text class="user__account">账号：{{ item.account }}</text>
            </view>
            <text v-if="item.relationship === 'PENDING_RECEIVED'" class="user__tag" @tap="goRequests">
              {{ RELATION_TEXT[item.relationship] }} ›
            </text>
            <text v-else-if="item.relationship !== 'NONE'" class="user__tag">
              {{ RELATION_TEXT[item.relationship] }}
            </text>
            <AppButton
              v-else
              type="primary"
              :block="false"
              :loading="sendingId === item.id"
              @click="addFriend(item)"
            >
              加好友
            </AppButton>
          </view>
        </view>
      </StateView>
    </view>
  </view>
</template>

<style lang="scss" scoped>
.search {
  display: flex;
  align-items: flex-start;
  gap: $space-sm;
  margin-top: $space-md;
}

.actions {
  display: flex;
  gap: $space-sm;
  margin-top: $space-md;
}

.hint {
  padding: $space-xl;
  text-align: center;
}

.list {
  display: flex;
  flex-direction: column;
}

.user {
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

  &__tag {
    font-size: $font-size-caption;
    color: $brand-primary;
  }
}
</style>
