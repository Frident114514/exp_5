<template>
  <view class="page">
    <StatePanel v-if="status === 'loading'" variant="loading" description="正在加载作者主页…" />

    <StatePanel
      v-else-if="status === 'notfound'"
      variant="notfound"
      title="作者不存在或已不可访问"
      description="该用户可能已禁用或已注销"
      action-text="返回"
      @action="goBack"
    />

    <StatePanel
      v-else-if="status === 'error'"
      variant="error"
      :description="errorMessage"
      action-text="重新加载"
      @action="reload"
    />

    <view v-else class="content">
      <view class="profile">
        <Avatar :url="profile?.avatarUrl" :name="profile?.nickname" :size="120" />
        <view class="profile__info">
          <text class="profile__name">{{ profile?.nickname || '用户' }}</text>
          <text class="profile__sub">公开动态 {{ total }} 条</text>
        </view>
      </view>

      <view v-if="showFriendBar" class="friend-bar">
        <template v-if="relationshipLoading">
          <text class="friend-bar__hint">正在加载好友状态…</text>
        </template>
        <template v-else-if="relationshipError">
          <text class="friend-bar__hint friend-bar__hint--error">{{ relationshipError }}</text>
          <text class="friend-bar__link" @tap="loadRelationship">重试</text>
        </template>
        <template v-else-if="relationship === 'NONE'">
          <text class="friend-bar__hint">还不是好友</text>
          <view
            class="friend-bar__button friend-bar__button--primary"
            :class="{ 'friend-bar__button--disabled': friendActing }"
            @tap="applyFriend"
          >
            申请好友
          </view>
        </template>
        <template v-else-if="relationship === 'PENDING_SENT'">
          <text class="friend-bar__hint">等待对方通过</text>
          <view class="friend-bar__button friend-bar__button--disabled">等待通过</view>
        </template>
        <template v-else-if="relationship === 'PENDING_RECEIVED'">
          <text class="friend-bar__hint">对方申请加你为好友</text>
          <view
            class="friend-bar__button friend-bar__button--primary"
            :class="{ 'friend-bar__button--disabled': friendActing }"
            @tap="acceptRequest"
          >
            接受
          </view>
          <view
            class="friend-bar__button friend-bar__button--ghost"
            :class="{ 'friend-bar__button--disabled': friendActing }"
            @tap="rejectRequest"
          >
            拒绝
          </view>
        </template>
        <template v-else-if="relationship === 'FRIEND'">
          <text class="friend-bar__hint">已是好友</text>
          <view class="friend-bar__button friend-bar__button--ghost" @tap="openFriendFeed">
            好友动态
          </view>
        </template>
      </view>

      <view v-if="firstLoading" class="list__state">
        <text class="list__hint">正在加载公开动态…</text>
      </view>

      <StatePanel
        v-else-if="listError && posts.length === 0"
        variant="error"
        :description="listError"
        action-text="重新加载"
        @action="reload"
      />

      <view v-else-if="posts.length === 0" class="list__state">
        <text class="list__hint">这个作者还没有公开动态</text>
      </view>

      <template v-else>
        <view class="list">
          <FeedPostCard
            v-for="post in posts"
            :key="post.id"
            :post="post"
            @open="openDetail"
            @author="openAuthor"
            @like="onLike"
            @rate="openRate"
            @comment="openComment"
          />
        </view>
        <view class="list__footer">
          <text v-if="loadingMore" class="list__hint">正在加载更多…</text>
          <text v-else-if="listError" class="list__retry" @tap="loadMorePosts">
            {{ listError }}，点击重试
          </text>
          <text v-else-if="hasMore" class="list__retry" @tap="loadMorePosts">上拉加载更多</text>
          <text v-else class="list__hint">没有更多了</text>
        </view>
      </template>
    </view>

    <PostActionSheet
      :visible="sheetVisible"
      :mode="sheetMode"
      :post-id="sheetPostId"
      :initial-rating="sheetRating"
      @update:visible="sheetVisible = $event"
      @comment-created="onCommentCreated"
      @rating-updated="onRatingUpdated"
    />
  </view>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import { onLoad, onPullDownRefresh, onReachBottom, onShow } from '@dcloudio/uni-app'
import Avatar from '@/components/Avatar.vue'
import FeedPostCard from '@/components/FeedPostCard.vue'
import PostActionSheet from '@/components/PostActionSheet.vue'
import StatePanel from '@/components/StatePanel.vue'
import { getAuthorPosts, getPublicProfile } from '@/api/profile.ts'
import { describeError, isNotFound } from '@/api/errors.ts'
import {
  getAuthorRelationship,
  handleFriendRequest,
  sendFriendRequest,
  type AuthorRelationship,
} from '@/api/friends.ts'
import { usePostInteractions } from '@/composables/usePostInteractions.ts'
import { authStore } from '@/stores/auth.ts'
import { toastError, toastSuccess } from '@/utils/feedback.ts'
import { requireLogin } from '@/utils/navigate.ts'
import { consumeDetailChanged } from '@/utils/detailRefresh.ts'
import type { PostSummary, PublicProfile } from '@/api/types.ts'

type PageStatus = 'loading' | 'ready' | 'error' | 'notfound'

const userId = ref(0)
const profile = ref<PublicProfile | null>(null)
const status = ref<PageStatus>('loading')
const errorMessage = ref('')

/* 与作者的好友关系：复用既有好友申请/接受接口，不新增关注关系。 */
const relationship = ref<AuthorRelationship>('NONE')
const relationshipRequestId = ref<number | null>(null)
const relationshipLoading = ref(false)
const relationshipError = ref('')
const friendActing = ref(false)

const showFriendBar = computed(() => {
  if (!profile.value || authStore.isAdmin) return false
  return relationship.value !== 'SELF'
})

const posts = ref<PostSummary[]>([])
const total = ref(0)
const page = ref(0)
const hasMore = ref(false)
const firstLoading = ref(false)
const loadingMore = ref(false)
const listError = ref('')

function goBack(): void {
  const pages = getCurrentPages()
  if (pages.length > 1) {
    uni.navigateBack()
    return
  }
  uni.reLaunch({ url: '/pages/square/index' })
}

async function loadProfile(): Promise<boolean> {
  status.value = 'loading'
  errorMessage.value = ''
  try {
    profile.value = await getPublicProfile(userId.value)
    status.value = 'ready'
    return true
  } catch (error) {
    if (isNotFound(error)) {
      status.value = 'notfound'
    } else {
      errorMessage.value = describeError(error)
      status.value = 'error'
    }
    return false
  }
}

async function loadRelationship(): Promise<void> {
  if (!profile.value) return
  if (authStore.isAdmin) {
    relationship.value = 'SELF'
    relationshipRequestId.value = null
    relationshipError.value = ''
    return
  }
  relationshipLoading.value = true
  relationshipError.value = ''
  try {
    const result = await getAuthorRelationship(profile.value.id)
    relationship.value = result.relationship
    relationshipRequestId.value = result.requestId
  } catch (error) {
    relationshipError.value = isNotFound(error) ? '作者已不可用' : '好友状态暂时无法获取'
  } finally {
    relationshipLoading.value = false
  }
}

async function applyFriend(): Promise<void> {
  if (friendActing.value || !profile.value) return
  if (!requireLogin()) return
  friendActing.value = true
  relationshipError.value = ''
  try {
    await sendFriendRequest(profile.value.id)
    toastSuccess('好友申请已发送')
    await loadRelationship()
  } catch (error) {
    // 重复申请/关系已变化时重新读取，按钮按真实关系恢复。
    toastError(describeError(error))
    await loadRelationship()
  } finally {
    friendActing.value = false
  }
}

async function handleIncoming(action: 'ACCEPT' | 'REJECT'): Promise<void> {
  if (friendActing.value) return
  const requestId = relationshipRequestId.value
  if (!requestId) {
    await loadRelationship()
    return
  }
  friendActing.value = true
  relationshipError.value = ''
  try {
    await handleFriendRequest(requestId, action)
    toastSuccess(action === 'ACCEPT' ? '已添加好友' : '已拒绝申请')
    await loadRelationship()
  } catch (error) {
    toastError(describeError(error))
    await loadRelationship()
  } finally {
    friendActing.value = false
  }
}

function acceptRequest(): void {
  void handleIncoming('ACCEPT')
}

function rejectRequest(): void {
  void handleIncoming('REJECT')
}

/** 复用广场的“好友动态”筛选，不另建关注列表。 */
function openFriendFeed(): void {
  if (!requireLogin()) return
  try {
    uni.setStorageSync('moments.pendingFriendFeed', '1')
  } catch {
    // 存储失败时仍进入广场，用户可自行切换好友动态。
  }
  uni.switchTab({ url: '/pages/square/index' })
}

async function loadPosts(reset: boolean): Promise<void> {
  if (reset) {
    if (firstLoading.value) return
    firstLoading.value = true
    page.value = 0
    hasMore.value = false
    listError.value = ''
  } else {
    if (loadingMore.value || !hasMore.value) return
    loadingMore.value = true
    listError.value = ''
  }
  try {
    const next = reset ? 1 : page.value + 1
    const result = await getAuthorPosts(userId.value, { page: next, pageSize: 10 })
    const incoming = Array.isArray(result.items) ? result.items : []
    if (reset) {
      posts.value = incoming
    } else {
      const known = new Set(posts.value.map((item) => item.id))
      posts.value = [...posts.value, ...incoming.filter((item) => !known.has(item.id))]
    }
    page.value = result.page ?? next
    total.value = typeof result.total === 'number' ? result.total : posts.value.length
    hasMore.value = posts.value.length < total.value
  } catch (error) {
    listError.value = describeError(error)
  } finally {
    if (reset) firstLoading.value = false
    else loadingMore.value = false
  }
}

async function reload(): Promise<void> {
  const ok = await loadProfile()
  if (ok) {
    await Promise.all([loadRelationship(), loadPosts(true)])
  }
}

function loadMorePosts(): void {
  if (!listError.value && !hasMore.value) return
  void loadPosts(false)
}

function openDetail(id: number): void {
  uni.navigateTo({ url: '/pages/detail/index?id=' + id })
}

function findPost(id: number): PostSummary | undefined {
  return posts.value.find((item) => item.id === id)
}

const {
  sheetVisible,
  sheetMode,
  sheetPostId,
  sheetRating,
  onLike,
  openComment,
  openRate,
  onCommentCreated,
  onRatingUpdated,
  openAuthor,
} = usePostInteractions(findPost)

onLoad((query) => {
  const raw = Number(query?.userId ?? query?.id)
  if (!Number.isInteger(raw) || raw <= 0) {
    status.value = 'notfound'
    return
  }
  userId.value = raw
  void reload()
})

onShow(() => {
  if (consumeDetailChanged() && userId.value > 0) void reload()
})

onPullDownRefresh(async () => {
  await reload()
  uni.stopPullDownRefresh()
})

onReachBottom(() => {
  void loadPosts(false)
})
</script>

<style scoped>
.page {
  min-height: 100vh;
  max-width: 960px;
  margin: 0 auto;
  padding: 32rpx 32rpx calc(72rpx + env(safe-area-inset-bottom));
  background: var(--page-background);
}

.profile {
  display: flex;
  align-items: center;
  gap: 24rpx;
  padding: 28rpx;
  border-radius: 24rpx;
  background: #ffffff;
  box-shadow: 0 4rpx 18rpx rgba(27, 71, 71, 0.05);
}

.profile__info {
  display: flex;
  flex-direction: column;
  gap: 8rpx;
  min-width: 0;
}

.profile__name {
  font-size: 36rpx;
  font-weight: 700;
  color: #15373a;
}

.profile__sub {
  font-size: 23rpx;
  color: #789091;
}

.friend-bar {
  display: flex;
  align-items: center;
  gap: 16rpx;
  margin-top: 18rpx;
  padding: 20rpx 24rpx;
  border-radius: 20rpx;
  background: #ffffff;
  box-shadow: 0 4rpx 18rpx rgba(27, 71, 71, 0.04);
}

.friend-bar__hint {
  flex: 1;
  min-width: 0;
  font-size: 24rpx;
  color: #536e70;
}

.friend-bar__hint--error {
  color: #b26a00;
}

.friend-bar__link {
  flex: 0 0 auto;
  font-size: 24rpx;
  color: var(--primary);
}

.friend-bar__button {
  flex: 0 0 auto;
  padding: 12rpx 28rpx;
  border-radius: 999rpx;
  font-size: 25rpx;
  font-weight: 600;
}

.friend-bar__button--primary {
  color: #ffffff;
  background: var(--brand-gradient);
}

.friend-bar__button--ghost {
  color: var(--primary);
  background: var(--primary-soft);
}

.friend-bar__button--disabled {
  opacity: 0.55;
}

.list {
  display: flex;
  flex-direction: column;
  gap: 20rpx;
  margin-top: 24rpx;
}

.list__state {
  padding: 60rpx 0;
  text-align: center;
}

.list__hint {
  font-size: 23rpx;
  color: #789091;
}

.list__retry {
  font-size: 23rpx;
  color: var(--primary);
}

.list__footer {
  display: flex;
  justify-content: center;
  padding: 28rpx 0 8rpx;
}

@media (min-width: 900px) {
  .list {
    display: grid;
    grid-template-columns: repeat(2, minmax(0, 1fr));
    align-items: start;
  }
}
</style>
