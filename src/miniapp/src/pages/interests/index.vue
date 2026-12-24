<template>
  <view class="page">
    <AppHeader eyebrow="兴趣与推荐" title="兴趣选择" description="选出你喜欢的方向，让推荐更贴近你的校园生活。" />
    <StatePanel v-if="status === 'loading'" variant="loading" description="正在加载兴趣目录…" />
    <StatePanel
      v-else-if="status === 'error'"
      variant="error"
      :description="errorMessage"
      action-text="重新加载"
      @action="load"
    />

    <template v-else>
      <view class="section">
        <view class="section__head">
          <text class="section__title">已选主题</text>
          <text class="section__extra">{{ selected.length }}/{{ maxSelected }}</text>
        </view>
        <text class="section__hint">首次选好兴趣并保存后，立即为你推荐好友和动态。之后修改的兴趣从下周一开始用于推荐。</text>

        <view v-for="group in grouped" :key="group.category" class="group">
          <text class="group__title">{{ group.category }}</text>
          <view class="chips">
            <view
              v-for="item in group.items"
              :key="item.id"
              class="chip"
              :class="{ 'chip--active': selected.includes(item.id) }"
              @tap="toggle(item.id)"
            >
              {{ item.name }}
            </view>
          </view>
        </view>

        <AppButton :loading="savingInterests" text="保存兴趣" @click="saveInterests" />
      </view>

      <view class="section">
        <view class="section__head">
          <text class="section__title">推荐设置</text>
        </view>
        <view class="switch-row">
          <view class="switch-row__text">
            <text class="switch-row__title">接收好友推荐</text>
            <text class="switch-row__hint">关闭后本周不再返回推荐名单，也不会触发生成</text>
          </view>
          <switch
            :checked="settings.receiveRecommendations"
            color="#116e69"
            @change="onReceiveChange"
          />
        </view>
        <view class="switch-row">
          <view class="switch-row__text">
            <text class="switch-row__title">允许自己被推荐</text>
            <text class="switch-row__hint">关闭后立即从他人的后续推荐结果中移除</text>
          </view>
          <switch
            :checked="settings.allowBeingRecommended"
            color="#116e69"
            @change="onAllowChange"
          />
        </view>
        <text v-if="savingSettings" class="section__saving">正在保存…</text>
      </view>

      <view class="section">
        <view class="section__head">
          <text class="section__title">本周好友推荐</text>
          <text class="section__extra">{{ recs.length }} 人</text>
        </view>
        <text v-if="recsLoading" class="section__hint">正在加载推荐…</text>
        <text v-else-if="recsError" class="section__hint section__hint--warn">{{ recsError }}</text>
        <template v-else>
          <view v-if="exhausted && recs.length === 0" class="rec-exhausted">
            <text class="section__hint">{{ recMessage || '本周推荐已处理完，可在设置中关闭好友推荐' }}</text>
            <text class="rec-exhausted__link" @tap="disableRecommendations">关闭好友推荐</text>
          </view>
          <text v-else-if="recs.length === 0" class="section__hint">
            {{ settings.receiveRecommendations ? '本周暂时没有合适的推荐' : '已关闭接收好友推荐' }}
          </text>
          <view v-for="rec in recs" :key="rec.user.id" class="rec">
            <Avatar :url="rec.user.avatarUrl" :name="rec.user.nickname" :size="72" />
            <view class="rec__body">
              <text class="rec__name">{{ rec.user.nickname }}</text>
              <text class="rec__reason">{{ rec.reasons.join('；') || '兴趣相近' }}</text>
            </view>
            <view class="rec__actions">
              <view class="rec__add" @tap="addFriend(rec.user.id)">加好友</view>
              <view class="rec__reject" @tap="rejectFriend(rec.user.id)">不感兴趣</view>
            </view>
          </view>
        </template>
      </view>

      <view class="section">
        <view class="section__head">
          <text class="section__title">为你推荐的动态</text>
          <text class="section__extra">{{ feedPosts.length }} 条</text>
        </view>
        <text v-if="feedLoading" class="section__hint">正在加载推荐动态…</text>
        <text v-else-if="feedError" class="section__hint section__hint--warn">{{ feedError }}</text>
        <text v-else-if="feedPosts.length === 0" class="section__hint">暂时没有可推荐的动态</text>
        <view v-else class="feed-list">
          <FeedPostCard
            v-for="post in feedPosts"
            :key="post.id"
            :post="post"
            @open="openPost"
            @author="openAuthor"
            @like="onLike"
            @rate="openRate"
            @comment="openComment"
          />
        </view>
      </view>
    </template>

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
/**
 * 兴趣与推荐 · 维护人：M05
 *
 * 契约：M01 `m01-interests-recommendations.md`（已合入 main，迁移 V7）
 *   GET /interests / GET|PUT /users/me/interests
 *   GET|PUT /users/me/recommendation-settings
 *   GET /friends/recommendations（每自然周最多 5 人）
 *
 * 兴趣是固定目录（与自由动态标签分离），最多 12 项；两个开关独立、保存后即时生效。
 * 推荐里的“加好友”复用 M01 好友接口，重复申请由服务端返回 409。
 */
import { computed, ref } from 'vue'
import { onShow } from '@dcloudio/uni-app'
import { consumeDetailChanged } from '@/utils/detailRefresh.ts'
import AppButton from '@/components/AppButton.vue'
import AppHeader from '@/components/AppHeader.vue'
import Avatar from '@/components/Avatar.vue'
import FeedPostCard from '@/components/FeedPostCard.vue'
import PostActionSheet from '@/components/PostActionSheet.vue'
import StatePanel from '@/components/StatePanel.vue'
import { postsApi } from '@/api/posts.ts'
import { usePostInteractions } from '@/composables/usePostInteractions.ts'
import type { PostSummary } from '@/api/types.ts'
import {
  getFriendRecommendations,
  getInterestCatalog,
  getMyInterests,
  getRecommendationSettings,
  rejectRecommendation,
  saveMyInterests,
  saveRecommendationSettings,
} from '@/api/interests.ts'
import type {
  FriendRecommendation,
  InterestCatalog,
  RecommendationSettings,
} from '@/api/types.ts'
import { describeError } from '@/api/errors.ts'
import { sendFriendRequest } from '@/api/friends.ts'
import { toastError, toastInfo, toastSuccess } from '@/utils/feedback.ts'
import { requireLogin } from '@/utils/navigate.ts'
import { authStore } from '@/stores/auth.ts'

type LoadStatus = 'loading' | 'ready' | 'error'

const status = ref<LoadStatus>('loading')
const errorMessage = ref('')
const catalog = ref<InterestCatalog | null>(null)
const selected = ref<number[]>([])
const settings = ref<RecommendationSettings>({
  receiveRecommendations: true,
  allowBeingRecommended: true,
})
const recs = ref<FriendRecommendation[]>([])
const exhausted = ref(false)
const recMessage = ref('')
const recsLoading = ref(false)
const recsError = ref('')
const savingInterests = ref(false)
const savingSettings = ref(false)
const feedPosts = ref<PostSummary[]>([])
const feedLoading = ref(false)
const feedError = ref('')
let feedSequence = 0
let recsSequence = 0

const maxSelected = computed(() => catalog.value?.maxSelected ?? 12)

const grouped = computed(() => {
  const map = new Map<string, Array<{ id: number; name: string }>>()
  for (const item of catalog.value?.items ?? []) {
    const list = map.get(item.category) ?? []
    list.push({ id: item.id, name: item.name })
    map.set(item.category, list)
  }
  return Array.from(map.entries()).map(([category, items]) => ({ category, items }))
})

async function load(): Promise<void> {
  if (!requireLogin()) return
  status.value = 'loading'
  errorMessage.value = ''
  try {
    const [catalogResult, selection, settingResult] = await Promise.all([
      getInterestCatalog(),
      getMyInterests(),
      getRecommendationSettings(),
    ])
    catalog.value = catalogResult
    selected.value = selection.tagIds
    settings.value = settingResult
    status.value = 'ready'
    void loadRecommendations()
    void loadFeed()
  } catch (error) {
    errorMessage.value = describeError(error)
    status.value = 'error'
  }
}

/** 首次保存后立即读取，后续由服务端按本周兴趣快照推荐。 */
async function loadFeed(): Promise<void> {
  const sequence = ++feedSequence
  feedLoading.value = true
  feedError.value = ''
  try {
    const result = await postsApi.list({ sort: 'RECOMMENDED', page: 1, pageSize: 5 })
    if (sequence !== feedSequence) return
    feedPosts.value = Array.isArray(result.items)
      ? result.items.filter(post => post.author.id !== authStore.user?.id)
      : []
  } catch {
    if (sequence !== feedSequence) return
    feedPosts.value = []
    feedError.value = '暂时无法加载推荐动态，请稍后重试'
  } finally {
    if (sequence === feedSequence) feedLoading.value = false
  }
}

async function loadRecommendations(): Promise<void> {
  const sequence = ++recsSequence
  recsLoading.value = true
  recsError.value = ''
  try {
    const result = await getFriendRecommendations()
    if (sequence !== recsSequence) return
    recs.value = result.items.filter(rec => rec.user.id !== authStore.user?.id)
    exhausted.value = !!result.exhausted
    recMessage.value = result.message ?? ''
  } catch (error) {
    if (sequence !== recsSequence) return
    recs.value = []
    recsError.value = describeError(error)
  } finally {
    if (sequence === recsSequence) recsLoading.value = false
  }
}

function toggle(id: number): void {
  const index = selected.value.indexOf(id)
  if (index >= 0) {
    selected.value = selected.value.filter((value) => value !== id)
    return
  }
  if (selected.value.length >= maxSelected.value) {
    toastInfo(`最多选择 ${maxSelected.value} 项兴趣`)
    return
  }
  selected.value = [...selected.value, id]
}

async function saveInterests(): Promise<void> {
  if (savingInterests.value) return
  savingInterests.value = true
  try {
    const result = await saveMyInterests(selected.value)
    selected.value = result.tagIds
    toastSuccess('兴趣已保存')
    // 首次非空保存也立即刷新：服务端保存成功后兴趣流和好友推荐不等待下周一。
    await Promise.all([loadRecommendations(), loadFeed()])
  } catch (error) {
    // 保存失败保留原选择，不伪装成功，也不触发刷新。
    toastError(describeError(error))
  } finally {
    savingInterests.value = false
  }
}

async function persistSettings(next: RecommendationSettings): Promise<void> {
  if (savingSettings.value) return
  savingSettings.value = true
  try {
    settings.value = await saveRecommendationSettings(next)
    void loadRecommendations()
  } catch (error) {
    settings.value = { ...settings.value }
    toastError(describeError(error))
  } finally {
    savingSettings.value = false
  }
}

/** uni-app 的 switch 事件在类型上被推断为 DOM Event，运行时才有 detail.value。 */
function readSwitchValue(event: Event): boolean {
  const detail = (event as unknown as { detail?: { value?: boolean } }).detail
  return Boolean(detail?.value)
}

function onReceiveChange(event: Event): void {
  void persistSettings({ ...settings.value, receiveRecommendations: readSwitchValue(event) })
}

function onAllowChange(event: Event): void {
  void persistSettings({ ...settings.value, allowBeingRecommended: readSwitchValue(event) })
}

async function addFriend(userId: number): Promise<void> {
  try {
    await sendFriendRequest(userId)
    toastSuccess('好友申请已发送')
    await loadRecommendations()
  } catch (error) {
    toastError(describeError(error))
  }
}

async function rejectFriend(userId: number): Promise<void> {
  try {
    await rejectRecommendation(userId)
    await loadRecommendations()
  } catch (error) {
    toastError(describeError(error))
  }
}

async function disableRecommendations(): Promise<void> {
  await persistSettings({ ...settings.value, receiveRecommendations: false })
}

/* 推荐动态卡片复用广场互动，不在本页另算统计或称号。 */
function findPost(id: number): PostSummary | undefined {
  return feedPosts.value.find((item) => item.id === id)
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

function openPost(id: number): void {
  uni.navigateTo({ url: '/pages/detail/index?id=' + id })
}

onShow(() => {
  if (consumeDetailChanged()) void load()
  if (status.value === 'loading') {
    void load()
  }
})
</script>

<style scoped>
.page {
  min-height: 100vh;
  padding: 32rpx;
  background: var(--page-background);
}

.section {
  margin-bottom: 24rpx;
  padding: 32rpx;
  border-radius: 24rpx;
  background: #ffffff;
  box-shadow: 0 6rpx 22rpx rgba(27, 71, 71, 0.055);
}

.section__head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
}

.section__title {
  font-size: 32rpx;
  font-weight: 700;
  color: #15373a;
}

.section__extra {
  font-size: 22rpx;
  color: var(--primary);
}

.section__hint {
  display: block;
  margin-top: 12rpx;
  font-size: 22rpx;
  line-height: 1.6;
  color: #789091;
}

.section__hint--warn {
  color: #b26a00;
}

.section__saving {
  display: block;
  margin-top: 12rpx;
  font-size: 21rpx;
  color: var(--primary);
}

.group {
  margin-top: 22rpx;
}

.group__title {
  display: block;
  margin-bottom: 12rpx;
  font-size: 23rpx;
  color: #536e70;
}

.chips {
  display: flex;
  flex-wrap: wrap;
  gap: 12rpx;
}

.chip {
  padding: 10rpx 24rpx;
  border-radius: 999rpx;
  background: #eef5f4;
  font-size: 24rpx;
  color: #536e70;
}

.chip--active {
  background: var(--brand-gradient);
  color: #ffffff;
  font-weight: 600;
}

.switch-row {
  display: flex;
  align-items: center;
  gap: 20rpx;
  margin-top: 20rpx;
}

.switch-row__text {
  flex: 1;
  display: flex;
  flex-direction: column;
}

.switch-row__title {
  font-size: 26rpx;
  color: #15373a;
}

.switch-row__hint {
  margin-top: 6rpx;
  font-size: 21rpx;
  color: #789091;
  line-height: 1.5;
}

.rec {
  display: flex;
  align-items: center;
  gap: 18rpx;
  margin-top: 22rpx;
}

.rec__avatar {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 76rpx;
  height: 76rpx;
  border-radius: 50%;
  background: #e5f6ef;
  color: var(--primary);
  font-size: 32rpx;
  font-weight: 600;
}

.rec__body {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
}

.rec__name {
  font-size: 26rpx;
  font-weight: 600;
  color: #15373a;
}

.rec__reason {
  margin-top: 4rpx;
  font-size: 21rpx;
  color: #789091;
  line-height: 1.5;
}

.rec__add {
  flex: 0 0 auto;
  padding: 8rpx 22rpx;
  border-radius: 999rpx;
  background: var(--primary-soft);
  color: var(--primary);
  font-size: 23rpx;
}

.rec__actions {
  flex: 0 0 auto;
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 8rpx;
}

.rec__reject {
  font-size: 21rpx;
  color: #789091;
}

.rec-exhausted {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 10rpx;
}

.rec-exhausted__link {
  font-size: 23rpx;
  font-weight: 600;
  color: var(--primary);
}

.feed-list {
  display: flex;
  flex-direction: column;
  gap: 18rpx;
  margin-top: 20rpx;
}
</style>
