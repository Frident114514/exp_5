<template>
  <view class="rank">
    <view class="frame">
      <CampusCover scene="rank" title="校园榜单" :subtitle="period">
        <view class="tabs glass">
          <view
            v-for="t in TABS"
            :key="t.key"
            class="tab"
            :class="{ 'tab--active': tab === t.key }"
            @tap="switchTab(t.key)"
          >
            {{ t.label }}
          </view>
        </view>
      </CampusCover>
      <view class="content">
        <view class="head">
          <text class="head__title">{{ heading }}</text>
          <view v-if="tab === 'dish' || tab === 'teacher'" class="types">
            <view class="type" :class="{ 'type--active': direction === 'RED' }" @tap="setDirection('RED')">红榜</view>
            <view class="type" :class="{ 'type--active': direction === 'BLACK' }" @tap="setDirection('BLACK')">黑榜</view>
          </view>
          <text v-else class="head__sub">热度</text>
        </view>
        <view v-if="tab === 'dish' || tab === 'teacher'" class="add-dish" role="button" @tap="submitEntry">
          ＋ 新增{{ tab === 'dish' ? '菜品' : '老师' }}
        </view>
        <StatePanel v-if="loading" variant="loading" description="正在加载榜单…" />
        <StatePanel v-else-if="errorMessage" variant="error" :description="errorMessage" action-text="重新加载" @action="reload" />

        <template v-else-if="tab === 'weekly'">
          <StatePanel
            v-if="!week || week.items.length === 0"
            variant="empty"
            title="本周还没有上榜动态"
            description="点赞、评论、评分都会计入热度"
          />
          <view v-else class="list">
            <view v-for="item in week.items" :key="item.postId" class="rank-row" hover-class="row--active" @tap="openPost(item.postId)">
              <text class="row__rank" :class="'place-' + item.rank">{{ item.rank }}</text>
              <view class="row__body">
                <text class="row__title">{{ summaries[item.postId]?.title || '查看热帖' }}</text>
                <text v-if="summaries[item.postId]" class="row__meta">{{ summaries[item.postId].author }}</text>
              </view>
              <view class="score"><image v-if="item.rank <= 3" class="fire" src="/static/campus/fire.png" />{{ item.score }}</view>
              <text class="row__arrow">›</text>
            </view>
          </view>
          <text class="tip">每周一更新统计周期，热度来自本周的点赞、评论和评分</text>
        </template>

        <template v-else-if="tab === 'hot'">
          <StatePanel
            v-if="!hot || hot.items.length === 0"
            variant="empty"
            title="本周还没有热搜"
            description="大家搜索的词会按自然周统计在这里"
          />
          <view v-else class="list">
            <view v-for="term in hot.items" :key="term.rank" class="rank-row" hover-class="row--active" @tap="openHotTerm(term.term)">
              <text class="row__rank" :class="'place-' + term.rank">{{ term.rank }}</text>
              <view class="row__body">
                <text class="row__title">{{ term.term }}</text>
              </view>
              <view class="score">{{ term.heatCount }}</view>
              <text class="row__arrow">›</text>
            </view>
          </view>
          <text class="tip">每人每周搜索同一个词只计一次热度</text>
        </template>

        <template v-else>
          <StatePanel
            v-if="!campusItems.length && !belowThreshold.length && !catalogPager.next"
            variant="empty"
            title="榜单暂无条目"
            description="本月有 5 位同学评分后，条目就能上榜"
            :action-text="tab === 'teacher' ? '提交老师' : undefined"
            @action="submitEntry"
          />
          <view v-if="campusItems.length" class="list">
            <view v-for="item in campusItems" :key="item.entity.id" class="entity-card">
              <text class="entity-card__rank" :class="'place-' + item.rank">{{ item.rank }}</text>
              <image v-if="item.entity.imageUrl" class="entity-card__image" :src="thumbnailMediaUrl(absoluteMediaUrl(item.entity.imageUrl))" mode="aspectFit" />
              <view v-else class="entity-card__placeholder">{{ item.entity.type === 'DISH' ? '菜品' : '老师' }}</view>
              <view class="entity-card__body">
                <view class="entity-card__title" @tap="openEntity(item.entity.id)">
                  <text class="row__title">{{ item.entity.name }}</text>
                  <text class="row__meta">平均评分 {{ item.ratingAverage == null ? '暂无' : Number(item.ratingAverage).toFixed(1) }} · {{ item.ratingCount }} 人评分</text>
                  <text class="row__meta">月度综合 {{ Number(item.contributionAverage).toFixed(2) }}</text>
                </view>
                <view class="entity-card__actions">
                  <view class="entity-action" :class="{ 'entity-action--active': entityFor(item.entity.id)?.liked }" role="button" @tap.stop="toggleEntityLike(item.entity.id)">
                    <image class="entity-action__icon" :src="entityFor(item.entity.id)?.liked ? '/static/campus/liked.png' : '/static/campus/heart.png'" />
                    <text>{{ entityFor(item.entity.id)?.likeCount ?? 0 }}</text>
                  </view>
                  <view class="entity-action" role="button" @tap.stop="openEntity(item.entity.id)">
                    <image class="entity-action__icon" src="/static/campus/comment.png" />
                    <text>{{ entityFor(item.entity.id)?.commentCount ?? 0 }}</text>
                  </view>
                </view>
                <view class="entity-card__rating">
                  <text class="entity-card__rating-label">{{ entityFor(item.entity.id)?.myRating ? '我的评分' : '拖动评分' }}</text>
                  <slider class="entity-card__slider" min="1" max="5" step="1" :value="entityFor(item.entity.id)?.myRating ?? 3"
                    active-color="#eb6844" background-color="#dce8e6" block-color="#15373a" :block-size="18"
                    @tap.stop @change="rateCampusEntity(item.entity.id, $event)" />
                  <text class="entity-card__rating-value">{{ entityFor(item.entity.id)?.myRating ?? 3 }}分</text>
                </view>
                <view class="entity-card__detail" role="button" @tap.stop="openEntity(item.entity.id)">点击可看详情</view>
              </view>
            </view>
          </view>

          <view v-if="rankPager.next" class="more" role="button" @tap="loadCampusPage('rank')">
            {{ rankPager.loading ? '正在加载…' : rankPager.failed ? '榜单加载失败，点此重试' : '查看更多名次' }}
          </view>

          <view v-if="belowThreshold.length" class="below">
            <text class="below__title">评价人数不足，暂未入榜</text>
            <text class="below__hint">仍可查看、点赞、评论与评分，达到 5 名评分用户后自动参榜</text>
            <view v-for="entity in belowThreshold" :key="entity.id" class="entity-card">
              <text class="entity-card__rank entity-card__rank--muted">—</text>
              <image v-if="entity.imageUrl" class="entity-card__image" :src="thumbnailMediaUrl(absoluteMediaUrl(entity.imageUrl))" mode="aspectFit" />
              <view v-else class="entity-card__placeholder">{{ entity.type === 'DISH' ? '菜品' : '老师' }}</view>
              <view class="entity-card__body">
                <view class="entity-card__title" @tap="openEntity(entity.id)">
                  <text class="row__title">{{ entity.name }}</text>
                  <text class="row__meta">平均评分 {{ entity.rating?.average == null ? '暂无' : Number(entity.rating.average).toFixed(1) }} · {{ ratingCountOf(entity) }} 人评分 · 暂未入榜</text>
                </view>
                <view class="entity-card__actions">
                  <view class="entity-action" :class="{ 'entity-action--active': entityFor(entity.id)?.liked }" role="button" @tap.stop="toggleEntityLike(entity.id)">
                    <image class="entity-action__icon" :src="entityFor(entity.id)?.liked ? '/static/campus/liked.png' : '/static/campus/heart.png'" />
                    <text>{{ entityFor(entity.id)?.likeCount ?? 0 }}</text>
                  </view>
                  <view class="entity-action" role="button" @tap.stop="openEntity(entity.id)">
                    <image class="entity-action__icon" src="/static/campus/comment.png" />
                    <text>{{ entity.commentCount ?? 0 }}</text>
                  </view>
                </view>
                <view class="entity-card__rating">
                  <text class="entity-card__rating-label">{{ entityFor(entity.id)?.myRating ? '我的评分' : '拖动评分' }}</text>
                  <slider class="entity-card__slider" min="1" max="5" step="1" :value="entityFor(entity.id)?.myRating ?? 3"
                    active-color="#eb6844" background-color="#dce8e6" block-color="#15373a" :block-size="18"
                    @tap.stop @change="rateCampusEntity(entity.id, $event)" />
                  <text class="entity-card__rating-value">{{ entityFor(entity.id)?.myRating ?? 3 }}分</text>
                </view>
                <view class="entity-card__detail" role="button" @tap.stop="openEntity(entity.id)">点击可看详情</view>
              </view>
            </view>
          </view>
          <view v-if="catalogPager.next" class="more" role="button" @tap="loadCampusPage('catalog')">
            {{ catalogPager.loading ? '正在加载…' : catalogPager.failed ? '未入榜条目加载失败，点此重试' : '查看更多条目' }}
          </view>
        </template>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
/**
 * 校园榜单 · 维护人：M05
 * 契约：specs/contracts/m04-campus-rankings.md
 *   GET /rankings/posts/weekly          本周十大热帖
 *   GET /rankings/campus?type&direction 菜品/老师红黑榜（自然月）
 *   GET /search/hot                    本周热搜
 * 前端只展示服务端口径，不自行算分或调名次。
 */
import { computed, ref } from 'vue'
import { onLoad, onShow } from '@dcloudio/uni-app'
import { consumeDetailChanged, thumbnailMediaUrl } from '@/utils/detailRefresh.ts'
import CampusCover from '@/components/CampusCover.vue'
import { openRoute, requireLogin } from '@/utils/navigate.ts'
import { buildRouteUrl } from '@/config/routes.ts'
import { postsApi } from '@/api/posts.ts'
import type { PageResult, PostSummary } from '@/api/types.ts'
import { formatDate, formatRelativeTime } from '@/utils/format.ts'
import { postExcerpt } from '@/utils/post.ts'
import StatePanel from '@/components/StatePanel.vue'
import { getCampusRank, getWeeklyPostRank, listCampusEntities } from '@/api/campus.ts'
import type { CampusDirection, CampusEntity, CampusEntityType, CampusRankItem, WeeklyPostRank } from '@/api/campus.ts'
import { getHotSearch } from '@/api/search.ts'
import type { HotSearchResult } from '@/api/types.ts'
import { describeError } from '@/api/errors.ts'
import { absoluteMediaUrl } from '@/config/env.ts'
import { likeEntity, rateEntity, unlikeEntity } from '@/api/campus.ts'
import { toastError, toastSuccess } from '@/utils/feedback.ts'

type Tab = 'weekly' | 'dish' | 'teacher' | 'hot'

const TABS: Array<{ key: Tab; label: string }> = [
  { key: 'weekly', label: '热帖' },
  { key: 'dish', label: '菜品' },
  { key: 'teacher', label: '老师' },
  { key: 'hot', label: '热搜' },
]

const PENDING_SEARCH_KEY = 'moments.pendingSearch'

const tab = ref<Tab>('weekly')
const direction = ref<CampusDirection>('RED')
const week = ref<WeeklyPostRank | null>(null)
const hot = ref<HotSearchResult | null>(null)
const campusItems = ref<CampusRankItem[]>([])
const catalog = ref<CampusEntity[]>([])
const belowThreshold = computed(() => {
  const rankedIds = new Set(campusItems.value.map(item => item.entity.id))
  return catalog.value.filter(
    entity => !rankedIds.has(entity.id) && !(entity.rankingEligible ?? (ratingCountOf(entity) >= 5)),
  )
})
const loading = ref(false)
const errorMessage = ref('')

const summaries = ref<Record<number, { title: string; author: string }>>({})
const firstPage = () => ({ next: 1, loading: false, failed: false })
const rankPager = ref(firstPage())
const catalogPager = ref(firstPage())
let requestId = 0
const entityBusy = ref<number[]>([])

const heading = computed(() => ({ weekly: '本周热帖', hot: '本周热搜', dish: '菜品月榜', teacher: '老师月榜' })[tab.value])
const period = computed(() => {
  if (tab.value === 'dish' || tab.value === 'teacher') {
    return `${Number(formatDate(Date.now()).slice(5, 7))} 月 · 当月评价`
  }
  if (tab.value === 'weekly') {
    const start = week.value?.weekStart
    const end = week.value?.weekEnd
    if (!start || !end) return '本周'
    // 周榜的结束日是下周一（不含），热搜的结束日是本周日（含）。
    const sunday = formatDate(Date.parse(end + 'T00:00:00Z') - 86400000)
    return `${start.slice(5).replace('-', '.')} – ${sunday.slice(5).replace('-', '.')}`
  }
  const current = hot.value
  if (!current) return '本周'
  const start = (current.windowStartDate ?? '').slice(5)
  const end = (current.windowEndDate ?? '').slice(5)
  return start && end ? `${start.replace('-', '.')} – ${end.replace('-', '.')}` : '按自然周统计'
})

function typeOf(): CampusEntityType {
  return tab.value === 'teacher' ? 'TEACHER' : 'DISH'
}

function ratingCountOf(entity: CampusEntity): number {
  return entity.rating?.count ?? entity.ratingCount ?? 0
}

function entityFor(id: number): CampusEntity | undefined {
  return catalog.value.find(item => item.id === id) ?? campusItems.value.find(item => item.entity.id === id)?.entity
}

function updateEntity(id: number, update: Partial<CampusEntity>): void {
  const ranked = campusItems.value.find(item => item.entity.id === id)
  const listed = catalog.value.find(item => item.id === id)
  if (ranked) Object.assign(ranked.entity, update)
  if (listed) Object.assign(listed, update)
  if (ranked && update.rating) {
    ranked.ratingAverage = update.rating.average
    ranked.ratingCount = update.rating.count
  }
}

async function toggleEntityLike(id: number): Promise<void> {
  if (!requireLogin() || entityBusy.value.includes(id)) return
  entityBusy.value = [...entityBusy.value, id]
  const wasLiked = !!entityFor(id)?.liked
  try {
    const result = wasLiked ? await unlikeEntity(id) : await likeEntity(id)
    updateEntity(id, {
      liked: result.active,
      likeCount: Math.max(0, (entityFor(id)?.likeCount ?? 0) + (result.active === wasLiked ? 0 : result.active ? 1 : -1)),
    })
  } catch (error) {
    toastError(describeError(error))
  } finally {
    entityBusy.value = entityBusy.value.filter(item => item !== id)
  }
}

async function rateCampusEntity(id: number, event: Event): Promise<void> {
  if (!requireLogin()) return
  const detail = (event as unknown as { detail?: { value?: number } }).detail
  const score = Math.round(Number(detail?.value))
  if (score < 1 || score > 5 || entityBusy.value.includes(id)) return
  entityBusy.value = [...entityBusy.value, id]
  try {
    const result = await rateEntity(id, score)
    updateEntity(id, { myRating: result.score, rating: result.rating, ratingCount: result.rating.count })
    toastSuccess('评分已更新')
  } catch (error) {
    toastError(describeError(error))
  } finally {
    entityBusy.value = entityBusy.value.filter(item => item !== id)
  }
}

// 周榜只含 ID 和热度，先从热门列表一次补齐摘要，未命中时才按 ID 查详情。
async function loadSummaries(ranking: WeeklyPostRank, id: number): Promise<void> {
  if (!ranking.items.length) return
  function display(post: PostSummary): void {
    summaries.value[post.id] = {
      title: postExcerpt(post.text, 52) || '分享了一段媒体内容',
      author: `${post.author.nickname} · ${formatRelativeTime(post.createdAt)}`,
    }
  }
  try {
    const feed = await postsApi.list({ sort: 'HOT', pageSize: 20 })
    if (id !== requestId) return
    for (const post of feed.items) display(post)
    const missing = ranking.items.filter(item => !summaries.value[item.postId])
    await Promise.all(missing.map(async ({ postId }) => {
      try {
        const post = await postsApi.detail(postId)
        if (id === requestId) display(post)
      } catch {
        // 单条摘要不可用时保留服务端名次和详情入口。
      }
    }))
  } catch {
    // 摘要不可用时保留周榜与热度。
  }
}

function nextPage(result: PageResult<unknown>): number {
  return result.page * result.pageSize < result.total ? result.page + 1 : 0
}

// 正式榜和目录的分页大小、排序不同。失败时只重试该页，保留已经展示的名次。
async function loadCampusPage(section: 'rank' | 'catalog'): Promise<void> {
  const id = requestId
  const pager = section === 'rank' ? rankPager.value : catalogPager.value
  const page = pager.next
  if (!page || pager.loading) return
  pager.loading = true
  pager.failed = false
  try {
    if (section === 'rank') {
      const ranked = await getCampusRank(typeOf(), direction.value, { page, pageSize: 20 })
      if (id !== requestId) return
      const seen = new Set(campusItems.value.map(item => item.entity.id))
      campusItems.value.push(...ranked.items.filter(item => !seen.has(item.entity.id)))
      pager.next = nextPage(ranked)
    } else {
      const entities = await listCampusEntities(typeOf(), { page, pageSize: 50 })
      if (id !== requestId) return
      const seen = new Set(catalog.value.map(entity => entity.id))
      catalog.value.push(...entities.items.filter(entity => !seen.has(entity.id)))
      pager.next = nextPage(entities)
    }
  } catch (error) {
    if (id !== requestId) return
    if (section === 'rank' && page === 1) throw error
    // 条目列表不可用时只展示正式榜，不影响榜单主体
    pager.failed = true
  } finally {
    pager.loading = false
  }
}

async function load(): Promise<void> {
  const id = ++requestId
  loading.value = true
  errorMessage.value = ''
  try {
    if (tab.value === 'weekly') {
      const ranking = await getWeeklyPostRank()
      if (id !== requestId) return
      week.value = ranking
      summaries.value = {}
      void loadSummaries(ranking, id)
    } else if (tab.value === 'hot') {
      const terms = await getHotSearch()
      if (id === requestId) hot.value = terms
    } else {
      campusItems.value = []
      catalog.value = []
      rankPager.value = firstPage()
      catalogPager.value = firstPage()
      await Promise.all([loadCampusPage('catalog'), loadCampusPage('rank')])
    }
  } catch (error) {
    if (id === requestId) errorMessage.value = describeError(error)
  } finally {
    if (id === requestId) loading.value = false
  }
}

function submitEntry(): void {
  const params = { type: typeOf() }
  if (requireLogin(buildRouteUrl('entitySubmit', params))) openRoute('entitySubmit', params)
}

function reload(): void {
  void load()
}

function switchTab(next: Tab): void {
  if (tab.value === next) return
  tab.value = next
  void load()
}

function setDirection(next: CampusDirection): void {
  if (direction.value === next) return
  direction.value = next
  void load()
}

function openPost(postId: number): void {
  openRoute('detail', { postId })
}

function openEntity(entityId: number): void {
  openRoute('entity', { id: entityId })
}

function openHotTerm(term: string): void {
  try {
    uni.setStorageSync(PENDING_SEARCH_KEY, term)
  } catch {
    // 存储失败时只跳到搜索页
  }
  openRoute('search')
}

onLoad(() => {
  void load()
})

onShow(() => {
  if (consumeDetailChanged()) void load()
})
</script>

<style lang="scss" scoped>
@import '../../styles/campus.scss';
.rank { @include campus-page(800px); }
.tabs { @include tabs; }
.tabs .tab { flex: 1; font-size: 15px; }
.tabs .tab--active { font-size: 16px; }
.head { display: flex; align-items: center; justify-content: space-between; padding: 15px 4px 12px; }
.head__title { font-size: $heading; font-weight: 750; }
.head__sub { color: $muted; font-size: 13px; padding-right: 26px; }
.types { display: flex; gap: 8px; }
.type { background: $surface; line-height: 32px; border-radius: 16px; color: $muted; font-size: 13px; padding: 0 17px; }
.type--active { background: $ink; color: $surface; font-weight: 650; }
.type--active:first-child { background: $accent; }
.list, .below { @include panel; overflow: hidden; }
.rank-row { display: flex; align-items: center; gap: 12px; padding: 16px; min-height: 62px; cursor: pointer; }
.rank-row + .rank-row { border-top: 1px solid $edge; }
.rank-row:first-child { background: linear-gradient(95deg, #fff3e4, #fffdf8); }
.row--active { opacity: .7; }
.row__rank { flex: none; width: 29px; text-align: center; font: italic 750 19px/29px Arial, sans-serif; color: #829495; border-radius: 9px; }
.place-1, .place-2, .place-3 { color: $surface; background: linear-gradient(145deg,#ff9162,#ea4936); }
.place-2 { background: linear-gradient(145deg,#ffc25b,#f47c30); }
.place-3 { background: linear-gradient(145deg,#88c9ba,#299486); }
.row__body { flex: 1; min-width: 0; display: flex; flex-direction: column; }
.row__title { font-size: 15px; font-weight: 600; line-height: 1.55; word-break: break-all; overflow: hidden; display: -webkit-box; -webkit-box-orient: vertical; -webkit-line-clamp: 2; }
.row__meta { font-size: $small; line-height: 1.6; color: $muted; margin-top: 4px; overflow-wrap: anywhere; }
.row__arrow { color: #9fadae; font-size: 21px; }
.score { display: flex; align-items: center; gap: 4px; font-size: 16px; font-weight: 650; color: $muted; }
.rank-row:nth-child(-n+3) .score { color: $accent; }
.fire { width: 15px; height: 15px; }
.tip { display: block; margin: 18px 4px; color: $muted; font-size: $small; text-align: center; }
.add-dish { margin: 0 0 14px; padding: 11px; text-align: center; color: var(--primary); background: var(--primary-soft); border-radius: 12px; font-size: 14px; font-weight: 600; }
.more { padding: 14px 0; text-align: center; color: $teal; font-size: $body; }
.below { margin-top: 18px; }
.below__title { display: block; padding: 16px 16px 4px; font-weight: 650; font-size: 16px; }
.below__hint { display: block; padding: 0 16px 12px; color: $muted; font-size: $small; }
.entity-card { display: flex; align-items: stretch; gap: 9px; padding: 12px; }
.entity-card + .entity-card { border-top: 1px solid $edge; }
.entity-card__rank { flex: none; align-self: flex-start; width: 24px; text-align: center; font: italic 750 16px/24px Arial,sans-serif; color: #829495; }
.entity-card__rank.place-1, .entity-card__rank.place-2, .entity-card__rank.place-3 { color: #fff; }
.entity-card__rank--muted { color: #aab7b7; }
.entity-card__image, .entity-card__placeholder { flex: 0 0 27%; width: 27%; min-height: 112px; max-height: 156px; border-radius: 9px; background: #edf4f2; }
.entity-card__image { object-fit: contain; }
.entity-card__placeholder { display: flex; align-items: center; justify-content: center; color: $muted; font-size: 13px; }
.entity-card__body { flex: 1; min-width: 0; display: flex; flex-direction: column; }
.entity-card__title { min-width: 0; }
.entity-card__actions { display: flex; gap: 14px; margin-top: auto; padding-top: 9px; }
.entity-action { display: flex; align-items: center; gap: 4px; min-height: 30px; color: $muted; font-size: 12px; }
.entity-action--active { color: $accent; }
.entity-action__icon { width: 16px; height: 16px; }
.entity-card__rating { display: flex; align-items: center; gap: 4px; min-width: 0; padding-top: 5px; }
.entity-card__rating-label, .entity-card__rating-value { flex: none; font-size: 10px; color: $muted; }
.entity-card__slider { flex: 1; min-width: 60px; margin: 0; }
.entity-card__detail { align-self: flex-start; margin-top: 5px; color: $teal; font-size: 12px; }
</style>
