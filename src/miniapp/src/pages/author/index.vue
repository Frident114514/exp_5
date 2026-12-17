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
import { ref } from 'vue'
import { onLoad, onPullDownRefresh, onReachBottom } from '@dcloudio/uni-app'
import Avatar from '@/components/Avatar.vue'
import FeedPostCard from '@/components/FeedPostCard.vue'
import PostActionSheet from '@/components/PostActionSheet.vue'
import StatePanel from '@/components/StatePanel.vue'
import { getAuthorPosts, getPublicProfile } from '@/api/profile.ts'
import { describeError, isNotFound } from '@/api/errors.ts'
import { usePostInteractions } from '@/composables/usePostInteractions.ts'
import type { PostSummary, PublicProfile } from '@/api/types.ts'

type PageStatus = 'loading' | 'ready' | 'error' | 'notfound'

const userId = ref(0)
const profile = ref<PublicProfile | null>(null)
const status = ref<PageStatus>('loading')
const errorMessage = ref('')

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
  if (ok) await loadPosts(true)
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
  max-width: 1200px;
  margin: 0 auto;
  padding: 24rpx 28rpx 60rpx;
  background:
    radial-gradient(circle at 0% 0%, rgba(255, 143, 184, 0.16), transparent 40%),
    #fff7fa;
}

.profile {
  display: flex;
  align-items: center;
  gap: 24rpx;
  padding: 28rpx;
  border-radius: 24rpx;
  background: #ffffff;
  box-shadow: 0 4rpx 18rpx rgba(28, 44, 76, 0.05);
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
  color: #1b2130;
}

.profile__sub {
  font-size: 23rpx;
  color: #8a93a5;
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
  color: #9aa2b1;
}

.list__retry {
  font-size: 23rpx;
  color: #e75480;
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
