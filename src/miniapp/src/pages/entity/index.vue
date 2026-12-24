<template>
  <view class="ent">
    <StatePanel v-if="loading" variant="loading" description="正在加载条目…" />
    <StatePanel v-else-if="errorMessage" variant="error" :description="errorMessage" action-text="重试" @action="load" />

    <template v-else-if="entity">
      <view class="card">
        <image v-if="entity.imageUrl" class="card__img" :src="thumbnailUrl(entity.imageUrl)" mode="widthFix" @tap="previewEntityImage" />
        <view class="card__body">
          <text class="card__type">{{ entity.type === 'DISH' ? '菜品' : '老师' }}</text>
          <text class="card__name">{{ entity.name }}</text>
          <text class="card__sub">{{ subtitle }}</text>
          <view class="card__rating">
            <text class="card__avg">{{ entity.rating?.average == null ? '—' : Number(entity.rating.average).toFixed(1) }}</text>
            <text class="card__count">{{ entity.ratingCount ?? entity.rating?.count ?? 0 }} 人评分</text>
            <text v-if="entity.rankingEligible === false" class="card__warn">评价人数不足，暂未入榜</text>
          </view>
        </view>
      </view>

      <view class="actions">
        <view class="btn" :class="{ 'btn--active': liked }" @tap="toggleLike">{{ liked ? '已赞' : '点赞' }} · {{ entity.likeCount ?? 0 }}</view>
      </view>

      <view class="rate">
        <text class="rate__label">我的评分</text>
        <view class="rate__stars">
          <text v-for="n in 5" :key="n" class="rate__star" :class="{ 'rate__star--on': n <= myScore }" @tap="rate(n)">★</text>
        </view>
        <text class="rate__hint">{{ myScore ? myScore + ' 分' : '点星评分，可修改' }}</text>
      </view>

      <view class="comments">
        <text class="comments__title">评论 · {{ entity.commentCount ?? comments.length }}</text>
        <StatePanel v-if="comments.length === 0 && !commentsLoading" variant="empty" title="还没有评论" description="说点什么吧" />
        <view v-for="c in comments" :key="c.id" class="comment">
          <text class="comment__author">{{ c.author?.nickname || '匿名' }}</text>
          <text class="comment__text">{{ c.content }}</text>
        </view>
      </view>

      <view class="composer">
        <input v-model="draft" class="composer__input" placeholder="写评论…" :maxlength="500" confirm-type="send" @confirm="submitComment" />
        <view class="composer__send" @tap="submitComment">发送</view>
      </view>
    </template>
  </view>
</template>

<script setup lang="ts">
/** 菜品/老师条目详情与互动 · M05（契约 m04-campus-rankings.md） */
import { computed, ref } from 'vue'
import { onLoad } from '@dcloudio/uni-app'
import StatePanel from '@/components/StatePanel.vue'
import {
  createEntityComment, getCampusEntity, likeEntity, listEntityComments, rateEntity, unlikeEntity,
} from '@/api/campus.ts'
import type { CampusComment, CampusEntity } from '@/api/campus.ts'
import { describeError } from '@/api/errors.ts'
import { absoluteMediaUrl } from '@/config/env.ts'
import { requireLogin } from '@/utils/navigate.ts'
import { toastError, toastSuccess } from '@/utils/feedback.ts'
import { markDetailChanged, thumbnailMediaUrl } from '@/utils/detailRefresh.ts'

const entity = ref<CampusEntity | null>(null)
const comments = ref<CampusComment[]>([])
const commentsLoading = ref(false)
const loading = ref(true)
const errorMessage = ref('')
const liked = ref(false)
const myScore = ref(0)
const draft = ref('')
let entityId = 0

const subtitle = computed(() => {
  const e = entity.value
  if (!e) return ''
  if (e.type === 'DISH') return [e.campus, e.cafeteria, e.floor].filter(Boolean).join(' · ')
  return e.department || ''
})

function thumbnailUrl(path: string): string {
  return absoluteMediaUrl(thumbnailMediaUrl(path))
}

function previewEntityImage(): void {
  const path = entity.value?.imageUrl
  if (!path) return
  const current = absoluteMediaUrl(path)
  uni.previewImage({ urls: [current], current })
}

async function load(): Promise<void> {
  if (!entityId) return
  loading.value = true
  errorMessage.value = ''
  try {
    entity.value = await getCampusEntity(entityId)
    liked.value = !!entity.value.liked
    myScore.value = entity.value.myRating ?? 0
    commentsLoading.value = true
    const page = await listEntityComments(entityId, { page: 1, pageSize: 20 })
    comments.value = page.items
  } catch (error) {
    errorMessage.value = describeError(error)
  } finally {
    loading.value = false
    commentsLoading.value = false
  }
}

async function toggleLike(): Promise<void> {
  if (!requireLogin()) return
  try {
    const result = liked.value ? await unlikeEntity(entityId) : await likeEntity(entityId)
    liked.value = result.active
    if (entity.value) entity.value.likeCount = Math.max(0, (entity.value.likeCount ?? 0) + (result.active ? 1 : -1))
    markDetailChanged()
    toastSuccess(result.active ? '已点赞' : '已取消')
  } catch (error) {
    toastError(describeError(error))
  }
}

async function rate(score: number): Promise<void> {
  if (!requireLogin()) return
  try {
    const result = await rateEntity(entityId, score)
    myScore.value = result.score
    if (entity.value) {
      entity.value.myRating = result.score
      entity.value.rating = result.rating
      entity.value.ratingCount = result.rating.count
    }
    markDetailChanged()
    toastSuccess('评分已更新')
  } catch (error) {
    toastError(describeError(error))
  }
}

async function submitComment(): Promise<void> {
  const content = draft.value.trim()
  if (!content) return
  if (!requireLogin()) return
  try {
    await createEntityComment(entityId, content)
    draft.value = ''
    const page = await listEntityComments(entityId, { page: 1, pageSize: 20 })
    comments.value = page.items
    toastSuccess('评论已发布')
  } catch (error) {
    toastError(describeError(error))
  }
}

onLoad((query) => {
  const id = Number(query?.id)
  entityId = Number.isInteger(id) && id > 0 ? id : 0
  if (!entityId) {
    loading.value = false
    errorMessage.value = '条目不存在'
    return
  }
  void load()
})
</script>

<style scoped>
.ent { min-height: 100vh; padding: 32rpx 32rpx calc(72rpx + env(safe-area-inset-bottom)); background: var(--page-background); }
.card { border-radius: 22rpx; background: #fff; overflow: hidden; box-shadow: 0 4rpx 18rpx rgba(27, 71, 71, 0.06); }
.card__img { display: block; width: 100%; height: auto; }
.card__body { padding: 26rpx; display: flex; flex-direction: column; }
.card__type { font-size: 20rpx; color: var(--primary); }
.card__name { margin-top: 6rpx; font-size: 38rpx; font-weight: 700; color: #15373a; }
.card__sub { margin-top: 6rpx; font-size: 22rpx; color: #536e70; }
.card__rating { display: flex; align-items: baseline; gap: 14rpx; margin-top: 16rpx; }
.card__avg { font-size: 40rpx; font-weight: 700; color: var(--primary); }
.card__count { font-size: 21rpx; color: #536e70; }
.card__warn { font-size: 20rpx; color: #b26a00; }
.actions { display: flex; gap: 14rpx; margin-top: 20rpx; }
.btn { flex: 1; padding: 20rpx 0; text-align: center; border-radius: 999rpx; background: #fff; color: var(--primary); font-size: 26rpx; }
.btn--active { background: #e5f6ef; font-weight: 600; }
.rate { margin-top: 20rpx; padding: 24rpx; border-radius: 20rpx; background: #fff; display: flex; flex-direction: column; gap: 10rpx; }
.rate__label { font-size: 26rpx; color: #15373a; font-weight: 600; }
.rate__stars { display: flex; gap: 16rpx; }
.rate__star { font-size: 46rpx; color: #d2e5e2; }
.rate__star--on { color: #ffb020; }
.rate__hint { font-size: 21rpx; color: #536e70; }
.comments { margin-top: 22rpx; }
.comments__title { font-size: 28rpx; font-weight: 600; color: #15373a; }
.comment { margin-top: 18rpx; padding: 20rpx; border-radius: 16rpx; background: #fff; display: flex; flex-direction: column; gap: 6rpx; }
.comment__author { font-size: 22rpx; color: var(--primary); }
.comment__text { font-size: 26rpx; color: #315255; line-height: 1.6; }
.composer { position: fixed; left: 0; right: 0; bottom: 0; display: flex; gap: 14rpx; padding: 16rpx 24rpx calc(16rpx + env(safe-area-inset-bottom)); background: #fff; border-top: 1rpx solid #e8efee; }
.composer__input { flex: 1; height: 68rpx; padding: 0 22rpx; border-radius: 999rpx; background: #eef5f4; font-size: 24rpx; }
.composer__send { flex: 0 0 auto; padding: 0 28rpx; height: 68rpx; line-height: 68rpx; border-radius: 999rpx; background: var(--brand-gradient); color: #fff; font-size: 24rpx; }
</style>
