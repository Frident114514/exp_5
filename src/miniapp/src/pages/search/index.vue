<template>
  <view class="search">
    <!-- 搜索框：回车或点按钮触发；打开独立搜索页，不改变广场的筛选状态 -->
    <view class="bar">
      <input
        v-model="keyword"
        class="bar__input"
        type="text"
        confirm-type="search"
        placeholder="搜动态、菜品或老师，也可以直接说一句话"
        placeholder-class="bar__placeholder"
        :maxlength="120"
        @confirm="onSearch"
      />
      <view class="bar__btn" hover-class="bar__btn--active" @tap="onSearch">搜索</view>
    </view>

    <!-- 吉祥物：固定悬浮，可拖动改变位置（位置会记住）；轻点展示搜索示例，选中示例只填入搜索框 -->
    <view
      class="chick"
      :class="['chick--' + mascotState, { 'chick--dragging': dragging, 'chick--pressed': pressed }]"
      :style="chickStyle"
      role="button"
      aria-label="打开搜索示例"
      :aria-expanded="showExamples ? 'true' : 'false'"
      @touchstart="onChickTouchStart"
      @touchmove.stop.prevent="onChickTouchMove"
      @touchend="onChickTouchEnd"
      @touchcancel="onChickTouchEnd"
      @tap="onChickActivate"
      @click="onChickActivate"
    >
      <view v-if="showExamples" class="chick__examples" @tap.stop>
        <text class="chick__examples-title">试试这样问</text>
        <view
          v-for="example in EXAMPLES"
          :key="example"
          class="chick__example"
          @tap.stop="pickExample(example)"
        >
          {{ example }}
        </view>
        <text class="chick__examples-hint">选好后点“搜索”再查询</text>
      </view>
      <view class="chick__bubble"><text class="chick__msg">{{ mascotMessage }}</text></view>
      <view class="chick__egg">
        <view class="chick__wing chick__wing--l" />
        <view class="chick__wing chick__wing--r" />
        <view class="chick__face">
          <view class="chick__eye chick__eye--l" />
          <view class="chick__eye chick__eye--r" />
          <view class="chick__mouth" />
        </view>
      </view>
      <view class="chick__feet">
        <view class="chick__foot" />
        <view class="chick__foot" />
      </view>
    </view>

    <view v-if="status === 'loading'" class="search-state">
      <text class="search-state__text">正在查找…</text>
      <view class="search-state__cancel" @tap="cancelSearch">取消</view>
    </view>

    <StatePanel
      v-else-if="status === 'error'"
      variant="error"
      description="暂时无法搜索，请稍后再试"
      action-text="重新搜索"
      @action="onSearch"
    />

    <template v-else-if="status === 'ready' && result">
      <StatePanel
        v-if="postCards.length === 0 && relatedItems.length === 0"
        variant="empty"
        title="暂时没找到相关动态"
        description="换个关键词试试"
        action-text="看看热搜"
        @action="backToHot"
      />

      <view v-else class="results">
        <text v-if="shortSummary" class="results__summary">{{ shortSummary }}</text>

        <view v-if="postCards.length" class="results__list">
          <FeedPostCard
            v-for="post in postCards"
            :key="post.id"
            :post="post"
            @open="openDetail"
            @author="openAuthor"
            @like="onLike"
            @rate="openRate"
            @comment="openComment"
          />
        </view>

        <view v-if="relatedItems.length" class="related">
          <text class="related__title">相关条目</text>
          <view
            v-for="item in relatedItems"
            :key="item.targetType + '-' + item.targetId"
            class="related-item"
            hover-class="related-item--active"
            @tap="openItem(item)"
          >
            <image v-if="item.coverUrl" class="related-item__cover" :src="coverSrc(item.coverUrl)" mode="aspectFill" />
            <view class="related-item__body">
              <view class="related-item__head">
                <text class="related-item__type" :class="'related-item__type--' + item.targetType.toLowerCase()">
                  {{ typeText(item.targetType) }}
                </text>
                <text class="related-item__title">{{ item.title || '（无标题）' }}</text>
              </view>
              <text v-if="item.excerpt" class="related-item__excerpt">{{ item.excerpt }}</text>
              <TagRow v-if="item.tags.length" :tags="item.tags" />
            </view>
          </view>
        </view>

        <view class="results__more">
          <text v-if="loadingMore" class="results__more-text">正在加载更多…</text>
          <text v-else-if="loadMoreError" class="results__more-link" @tap="loadMoreResults">
            {{ loadMoreError }}，点击重试
          </text>
          <text v-else-if="hasMore" class="results__more-link" @tap="loadMoreResults">加载更多</text>
        </view>
      </view>
    </template>

    <!-- 未搜索时展示热搜与吉祥物 -->
    <view v-if="showHot" class="hot">
      <view class="hot__head">
        <text class="hot__title">本周热搜</text>
        <text class="hot__window">{{ hotWeekText }}</text>
      </view>

      <view
        v-for="term in hot?.items || []"
        :key="term.rank"
        class="hot__row"
        hover-class="hot__row--active"
        @tap="onHotTerm(term.term)"
      >
        <text class="hot__rank" :class="{ 'hot__rank--top': term.rank <= 3 }">{{ term.rank }}</text>
        <text class="hot__term">{{ term.term }}</text>
        <text class="hot__heat">{{ term.heatCount }}</text>
      </view>

      <text v-if="hotStatus === 'loading'" class="hot__empty">正在加载热搜…</text>
      <text v-else-if="hotStatus === 'error'" class="hot__empty">热搜加载失败，搜索不受影响</text>
      <text v-else-if="hot && hot.items.length === 0" class="hot__empty">本周还没有人搜索过内容</text>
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
/**
 * 独立搜索页 · 维护人：M05
 *
 * 契约：M03 `specs/contracts/m03-search-hot.md`
 *   - POST /search/natural：返回真实动态和菜品/老师条目；模型或检索过程只留在受控日志，
 *     页面不展示 engineMode/fallbackReason、解析条件、匹配分数或请求参数；
 *   - GET /search/hot：自然周 Top 10，游客可看；
 *   - 动态结果再次读取权威详情后直接复用广场卡片，互动摘要与真实数据一致。
 */
import { computed, ref } from 'vue'
import { onLoad, onShow } from '@dcloudio/uni-app'
import FeedPostCard from '@/components/FeedPostCard.vue'
import PostActionSheet from '@/components/PostActionSheet.vue'
import StatePanel from '@/components/StatePanel.vue'
import TagRow from '@/components/TagRow.vue'
import { getHotSearch, searchNatural } from '@/api/search.ts'
import { postsApi } from '@/api/posts.ts'
import { usePostInteractions } from '@/composables/usePostInteractions.ts'
import type { HotSearchResult, PostSummary, SearchItem, SearchResult } from '@/api/types.ts'
import { absoluteMediaUrl } from '@/config/env.ts'
import { toastInfo } from '@/utils/feedback.ts'

type PanelStatus = 'idle' | 'loading' | 'ready' | 'error'

const keyword = ref('')
const status = ref<PanelStatus>('idle')
const result = ref<SearchResult | null>(null)
const hot = ref<HotSearchResult | null>(null)
const hotStatus = ref<PanelStatus>('idle')

/* 真实卡片与相关条目分开渲染：菜品/老师不冒充动态。 */
const postCards = ref<PostSummary[]>([])
const relatedItems = ref<SearchItem[]>([])
const searchedKeyword = ref('')
const page = ref(1)
const hasMore = ref(false)
const loadingMore = ref(false)
const loadMoreError = ref('')

/** 吉祥物示例问题：只填入搜索框，用户点“搜索”后才请求。 */
const EXAMPLES = [
  '今天食堂有什么好吃的',
  '最近有什么需要帮忙的求助',
  '这周大家都在聊什么',
  '有哪些老师被推荐了',
]
const showExamples = ref(false)
const pressed = ref(false)
const PENDING_SEARCH_KEY = 'moments.pendingSearch'
let searchToken = 0

const hotWeekText = computed(() => {
  const current = hot.value
  if (!current) return '本周'
  const start = (current.windowStartDate ?? '').slice(5)
  const end = (current.windowEndDate ?? '').slice(5)
  return start && end ? `${start} ~ ${end}` : '本周'
})

const showHot = computed(() => status.value === 'idle' || status.value === 'error')

const MAX_SUMMARY_LENGTH = 80
const TECHNICAL_SUMMARY_TERMS =
  /模型|检索|查询|候选|匹配|分数|接口|引擎|降级|提示词|请求参数|响应|堆栈|异常|步骤|engine|fallback|prompt|sql|http|json|trace|debug/i

function trimCodePoints(text: string, max: number): string {
  const chars = Array.from(text)
  return chars.length > max ? chars.slice(0, max).join('') : text
}

/** 只保留用户需要的结果说明，去掉 Markdown/过程性内容并限制最多 80 字。 */
function cleanSummary(raw: string | null | undefined): string {
  if (!raw) return ''
  const text = raw
    .replace(/```[\s\S]*?```/g, ' ')
    .replace(/[#*_`>~]/g, '')
    .replace(/\s+/g, ' ')
    .trim()
  if (!text || TECHNICAL_SUMMARY_TERMS.test(text)) return ''
  return trimCodePoints(text, MAX_SUMMARY_LENGTH)
}

const shortSummary = computed(() => {
  const current = result.value
  if (!current) return ''
  // M03 在 parsedIntent.intentSummary 中提供清洗后的结果性短介绍（最多 80 字）。
  const cleaned = cleanSummary(current.parsedIntent?.intentSummary)
  if (cleaned) return cleaned
  const keywordText = searchedKeyword.value.trim()
  if (!keywordText) return ''
  const suffix = postCards.value.length > 0 ? '相关的动态' : '相关的内容'
  return trimCodePoints(`为你找到与“${keywordText}”${suffix}`, MAX_SUMMARY_LENGTH)
})

type MascotState = 'idle' | 'thinking' | 'happy' | 'empty' | 'error'

/** 吉祥物状态直接映射搜索链路，不额外发请求，也不展示内部过程。 */
const mascotState = computed<MascotState>(() => {
  if (status.value === 'loading') return 'thinking'
  if (status.value === 'error') return 'error'
  if (status.value === 'ready' && result.value) {
    return postCards.value.length === 0 && relatedItems.value.length === 0 ? 'empty' : 'happy'
  }
  return 'idle'
})

const mascotMessage = computed(() => {
  switch (mascotState.value) {
    case 'thinking':
      return '正在查找…'
    case 'error':
      return '暂时无法搜索，请稍后再试'
    case 'empty':
      return '暂时没找到相关动态，换个关键词试试'
    case 'happy':
      return '为你找到了相关动态'
    default:
      return showExamples.value ? '点一个示例，填好后点“搜索”' : '想找点什么？点我看看示例'
  }
})

/* ---------------------------------------------------------------
 * 吉祥物拖拽：touchstart 记录起点，touchmove 换算成 fixed 的 left/top，
 * 位置存本地缓存，下次进入搜索页保持。拖动时禁止页面滚动，避免串动。
 * --------------------------------------------------------------- */
const MASCOT_POS_KEY = 'moments.mascot.position'
const MASCOT_SIZE = 110 // 约为吉祥物最大边长（px），用于边界收束

const chickPos = ref<{ x: number; y: number } | null>(null)
const dragging = ref(false)
let dragStart = { x: 0, y: 0, left: 0, top: 0 }
let movedDistance = 0
let touchActive = false
/** 轻触结束后浏览器可能再派发 click，用时间窗去重；桌面端 click 没有 touch 事件。 */
let suppressActivateUntil = 0
let lastActivateAt = 0

const chickStyle = computed(() => {
  if (!chickPos.value) return ''
  return `left:${chickPos.value.x}px;top:${chickPos.value.y}px;bottom:auto;`
})

function windowSize(): { width: number; height: number } {
  const info = uni.getSystemInfoSync()
  return { width: info.windowWidth, height: info.windowHeight }
}

function clampPosition(x: number, y: number): { x: number; y: number } {
  const size = windowSize()
  const maxX = Math.max(4, size.width - MASCOT_SIZE - 4)
  // 底部留出 tabBar 的高度，避免拖到导航栏下面
  const maxY = Math.max(8, size.height - MASCOT_SIZE - 70)
  return {
    x: Math.min(Math.max(x, 4), maxX),
    y: Math.min(Math.max(y, 8), maxY),
  }
}

/** 小程序 touch 事件在模板类型里是 Event，实际带 touches。 */
function firstTouch(event: Event): { clientX: number; clientY: number } | null {
  const touches = (event as unknown as { touches?: Array<{ clientX: number; clientY: number }> }).touches
  return touches?.[0] ?? null
}

function onChickTouchStart(event: Event): void {
  const touch = firstTouch(event)
  if (!touch) return
  pressed.value = true
  touchActive = true
  dragging.value = false
  movedDistance = 0
  const size = windowSize()
  const current = chickPos.value ?? { x: 14, y: size.height - 250 }
  dragStart = { x: touch.clientX, y: touch.clientY, left: current.x, top: current.y }
}

function onChickTouchMove(event: Event): void {
  if (!touchActive) return
  const touch = firstTouch(event)
  if (!touch) return
  const dx = touch.clientX - dragStart.x
  const dy = touch.clientY - dragStart.y
  movedDistance = Math.max(movedDistance, Math.sqrt(dx * dx + dy * dy))
  if (movedDistance < 8) return
  dragging.value = true
  chickPos.value = clampPosition(dragStart.left + dx, dragStart.top + dy)
}

function onChickTouchEnd(): void {
  if (!touchActive) return
  touchActive = false
  pressed.value = false
  const wasTap = movedDistance < 8
  dragging.value = false
  if (wasTap) {
    // 轻点由 touchend 触发展示示例；阻止随后合成的 click 再切换一次。
    suppressActivateUntil = Date.now() + 450
    activateExamples()
    return
  }
  // 拖动结束后同样屏蔽可能迟到的 tap/click，避免误开示例层。
  suppressActivateUntil = Date.now() + 450
  try {
    uni.setStorageSync(MASCOT_POS_KEY, chickPos.value)
  } catch {
    // 存储失败只影响下次记忆，不影响本次拖动
  }
}

/** tap/click 去重后的统一激活入口：只打开示例层，不发起搜索或模型调用。 */
function onChickActivate(): void {
  const now = Date.now()
  if (now < suppressActivateUntil) return
  if (now - lastActivateAt < 250) return
  lastActivateAt = now
  pressed.value = false
  activateExamples()
}

function activateExamples(): void {
  showExamples.value = !showExamples.value
}

/** 选中示例只填入搜索框，由用户点“搜索”确认后才发起检索。 */
function pickExample(example: string): void {
  keyword.value = example
  showExamples.value = false
}

function restoreChickPosition(): void {
  try {
    const stored = uni.getStorageSync(MASCOT_POS_KEY) as { x?: unknown; y?: unknown } | ''
    if (stored && typeof stored === 'object' && typeof stored.x === 'number' && typeof stored.y === 'number') {
      chickPos.value = clampPosition(stored.x, stored.y)
    }
  } catch {
    // 忽略：读不到就用默认左下角
  }
}

function typeText(type: SearchItem['targetType']): string {
  return type === 'POST' ? '动态' : type === 'DISH' ? '菜品' : '老师'
}

function coverSrc(url: string): string {
  return absoluteMediaUrl(url)
}

/** 动态结果必须有完整权威数据才展示卡片；搜索接口只返回摘要，因此按 ID 读取详情。 */
async function resolvePostCards(
  items: SearchItem[],
  token: number,
): Promise<PostSummary[]> {
  const postItems = items.filter((item) => item.targetType === 'POST')
  const resolved = await Promise.all(
    postItems.map(async (item) => {
      try {
        return await postsApi.detail(item.targetId)
      } catch {
        return null
      }
    }),
  )
  if (token !== searchToken) return []
  return resolved.filter((item): item is PostSummary => item !== null)
}

function mergeRelated(incoming: SearchItem[]): void {
  const known = new Set(relatedItems.value.map((item) => `${item.targetType}-${item.targetId}`))
  for (const item of incoming) {
    const key = `${item.targetType}-${item.targetId}`
    if (known.has(key)) continue
    known.add(key)
    relatedItems.value = [...relatedItems.value, item]
  }
}

async function loadHot(): Promise<void> {
  hotStatus.value = 'loading'
  try {
    hot.value = await getHotSearch()
    hotStatus.value = 'ready'
  } catch {
    hotStatus.value = 'error'
  }
}

async function runSearch(raw: string): Promise<void> {
  const query = raw.trim()
  if (query.length === 0) {
    toastInfo('请输入搜索内容')
    return
  }
  const token = ++searchToken
  searchedKeyword.value = query
  status.value = 'loading'
  result.value = null
  postCards.value = []
  relatedItems.value = []
  page.value = 1
  hasMore.value = false
  loadMoreError.value = ''
  loadingMore.value = false
  try {
    const response = await searchNatural({ query })
    if (token !== searchToken) return
    const cards = await resolvePostCards(response.items, token)
    if (token !== searchToken) return
    const related = response.items.filter((item) => item.targetType !== 'POST')
    // 有动态命中但全部详情读取失败时，不把“无结果”误报成成功。
    if (
      response.items.some((item) => item.targetType === 'POST') &&
      cards.length === 0 &&
      related.length === 0
    ) {
      status.value = 'error'
      return
    }
    result.value = response
    postCards.value = cards
    relatedItems.value = related
    page.value = response.page ?? 1
    const pageSize = response.pageSize ?? 10
    hasMore.value = page.value * pageSize < (response.total ?? 0)
    status.value = 'ready'
  } catch {
    if (token !== searchToken) return
    status.value = 'error'
  }
}

async function loadMoreResults(): Promise<void> {
  if (loadingMore.value || !hasMore.value || status.value !== 'ready') return
  const token = searchToken
  const nextPage = page.value + 1
  loadingMore.value = true
  loadMoreError.value = ''
  try {
    const response = await searchNatural({ query: searchedKeyword.value, page: nextPage })
    if (token !== searchToken) return
    const cards = await resolvePostCards(response.items, token)
    if (token !== searchToken) return
    const knownPosts = new Set(postCards.value.map((item) => item.id))
    postCards.value = [
      ...postCards.value,
      ...cards.filter((item) => !knownPosts.has(item.id)),
    ]
    mergeRelated(response.items.filter((item) => item.targetType !== 'POST'))
    if (result.value) {
      result.value = {
        ...result.value,
        items: [...result.value.items, ...response.items],
        page: response.page ?? nextPage,
      }
    }
    page.value = response.page ?? nextPage
    const pageSize = response.pageSize ?? 10
    hasMore.value = page.value * pageSize < (result.value?.total ?? 0)
  } catch {
    if (token !== searchToken) return
    loadMoreError.value = '加载更多失败'
  } finally {
    if (token === searchToken) loadingMore.value = false
  }
}

function cancelSearch(): void {
  searchToken += 1
  loadingMore.value = false
  status.value = 'idle'
  result.value = null
  postCards.value = []
  relatedItems.value = []
  loadMoreError.value = ''
}

function onSearch(): void {
  showExamples.value = false
  void runSearch(keyword.value)
}

function onHotTerm(term: string): void {
  keyword.value = term
  showExamples.value = false
  void runSearch(term)
}

function backToHot(): void {
  status.value = 'idle'
  result.value = null
  postCards.value = []
  relatedItems.value = []
  loadMoreError.value = ''
}

/* 动态卡片互动：与广场/作者主页复用同一套点赞、评分、评论。 */
function findPost(id: number): PostSummary | undefined {
  return postCards.value.find((item) => item.id === id)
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

function openDetail(id: number): void {
  uni.navigateTo({ url: '/pages/detail/index?id=' + id })
}

function openItem(item: SearchItem): void {
  if (item.targetType === 'POST') {
    openDetail(item.targetId)
    return
  }
  uni.navigateTo({ url: '/pages/entity/index?id=' + item.targetId })
}

onLoad((query) => {
  restoreChickPosition()
  void loadHot()
  const initial = typeof query?.q === 'string' ? query.q : ''
  if (initial.trim().length > 0) {
    keyword.value = initial
    void runSearch(initial)
  }
})

onShow(() => {
  // 从榜单/其他入口带过来的待搜索词（tab 页无法通过 query 传参）
  let pending = ''
  try {
    pending = String(uni.getStorageSync(PENDING_SEARCH_KEY) || '')
  } catch {
    pending = ''
  }
  if (!pending) return
  try {
    uni.removeStorageSync(PENDING_SEARCH_KEY)
  } catch {
    // 忽略清理失败
  }
  keyword.value = pending
  void runSearch(pending)
})
</script>

<style scoped>
.search {
  min-height: 100vh;
  max-width: 960px;
  margin: 0 auto;
  padding: 24rpx 28rpx 60rpx;
  background:
    radial-gradient(circle at 12% 0%, rgba(255, 143, 184, 0.18), transparent 42%),
    #fff7fa;
}

.bar {
  display: flex;
  align-items: center;
  gap: 16rpx;
  padding: 14rpx 14rpx 14rpx 26rpx;
  border: 1rpx solid #e2e8f4;
  border-radius: 999rpx;
  background: #ffffff;
  box-shadow: 0 12rpx 40rpx rgba(35, 55, 95, 0.08);
}

.bar__input {
  flex: 1;
  height: 64rpx;
  font-size: 28rpx;
  color: #1c2434;
}

.bar__placeholder {
  color: #a3abba;
  font-size: 26rpx;
}

.bar__btn {
  flex: 0 0 auto;
  padding: 0 34rpx;
  height: 64rpx;
  line-height: 64rpx;
  border-radius: 999rpx;
  background: linear-gradient(135deg, #ff8fb8, #ff5c93);
  color: #ffffff;
  font-size: 26rpx;
  font-weight: 600;
}

.bar__btn--active {
  opacity: 0.86;
}

.hint {
  margin-top: 18rpx;
  font-size: 22rpx;
  color: #6b7688;
  line-height: 1.5;
}

.hint--warn {
  color: #b26a00;
}

.search-state {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 24rpx;
  padding: 96rpx 20rpx;
}

.search-state__text {
  font-size: 30rpx;
  color: #5a6477;
}

.search-state__cancel {
  padding: 14rpx 48rpx;
  border-radius: 999rpx;
  background: #ffffff;
  border: 1rpx solid #e4e9f3;
  color: #e75480;
  font-size: 26rpx;
}

.results {
  margin-top: 24rpx;
  display: flex;
  flex-direction: column;
  gap: 18rpx;
}

.results__summary {
  padding: 4rpx 6rpx;
  font-size: 28rpx;
  line-height: 1.6;
  color: #3a4252;
}

.results__list {
  display: flex;
  flex-direction: column;
  gap: 18rpx;
}

.related {
  display: flex;
  flex-direction: column;
  gap: 14rpx;
  padding: 24rpx;
  border-radius: 22rpx;
  background: #ffffff;
  box-shadow: 0 4rpx 18rpx rgba(28, 44, 76, 0.05);
}

.related__title {
  font-size: 27rpx;
  font-weight: 700;
  color: #1b2334;
}

.related-item {
  display: flex;
  gap: 18rpx;
  padding: 16rpx;
  border-radius: 16rpx;
  background: #fafbfd;
}

.related-item--active {
  background: #f4f6fb;
}

.related-item__cover {
  flex: 0 0 auto;
  width: 120rpx;
  height: 120rpx;
  border-radius: 14rpx;
  background: #eef1f7;
}

.related-item__body {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 8rpx;
}

.related-item__head {
  display: flex;
  align-items: center;
  gap: 12rpx;
}

.related-item__type {
  flex: 0 0 auto;
  padding: 2rpx 12rpx;
  border-radius: 8rpx;
  font-size: 20rpx;
  color: #e75480;
  background: #fff0f5;
}

.related-item__type--dish {
  color: #b26a00;
  background: #fff4e0;
}

.related-item__type--teacher {
  color: #0f8a6a;
  background: #e6f7f1;
}

.related-item__title {
  flex: 1;
  min-width: 0;
  font-size: 27rpx;
  font-weight: 600;
  color: #23293a;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.related-item__excerpt {
  font-size: 23rpx;
  line-height: 1.55;
  color: #5a6477;
  display: -webkit-box;
  overflow: hidden;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 2;
}

.results__more {
  padding: 8rpx 0 12rpx;
  text-align: center;
}

.results__more-text {
  font-size: 23rpx;
  color: #9aa2b1;
}

.results__more-link {
  font-size: 24rpx;
  color: #e75480;
}

.results__head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  padding: 0 6rpx;
}

.results__total {
  font-size: 24rpx;
  color: #e75480;
}

.results__mode {
  font-size: 22rpx;
  color: #9aa2b1;
}

.hit {
  display: flex;
  gap: 20rpx;
  padding: 24rpx;
  border-radius: 22rpx;
  background: #ffffff;
  box-shadow: 0 4rpx 18rpx rgba(28, 44, 76, 0.05);
}

.hit--active {
  background: #fafbff;
}

.hit__cover {
  flex: 0 0 auto;
  width: 150rpx;
  height: 150rpx;
  border-radius: 16rpx;
  background: #eef1f7;
}

.hit__body {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
}

.hit__top {
  display: flex;
  align-items: center;
  gap: 12rpx;
}

.hit__type {
  flex: 0 0 auto;
  padding: 2rpx 12rpx;
  border-radius: 8rpx;
  font-size: 20rpx;
  color: #e75480;
  background: #fff0f5;
}

.hit__type--dish {
  color: #b26a00;
  background: #fff4e0;
}

.hit__type--teacher {
  color: #0f8a6a;
  background: #e6f7f1;
}

.hit__reason {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: 20rpx;
  color: #9aa2b1;
}

.hit__title {
  margin-top: 10rpx;
  font-size: 30rpx;
  font-weight: 700;
  color: #1b2334;
  line-height: 1.4;
}

.hit__excerpt {
  margin-top: 8rpx;
  font-size: 24rpx;
  color: #5a6477;
  line-height: 1.55;
}

.hit__meta {
  display: flex;
  gap: 18rpx;
  margin-top: 12rpx;
  font-size: 21rpx;
  color: #9aa2b1;
}

.hot {
  margin-top: 32rpx;
  padding: 28rpx;
  border-radius: 24rpx;
  background: #ffffff;
  box-shadow: 0 4rpx 18rpx rgba(28, 44, 76, 0.05);
}

.hot__head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  margin-bottom: 8rpx;
}

.hot__title {
  font-size: 30rpx;
  font-weight: 700;
  color: #1b2334;
}

.hot__window {
  font-size: 21rpx;
  color: #9aa2b1;
}

.hot__row {
  display: flex;
  align-items: center;
  gap: 18rpx;
  padding: 18rpx 0;
  border-bottom: 1rpx solid #f2f4f8;
}

.hot__row--active {
  background: #fafbff;
}

.hot__rank {
  flex: 0 0 auto;
  width: 40rpx;
  font-size: 24rpx;
  font-weight: 700;
  color: #9aa2b1;
  text-align: center;
}

.hot__rank--top {
  color: #e5484d;
}

.hot__term {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: 27rpx;
  color: #2a3245;
}

.hot__heat {
  flex: 0 0 auto;
  font-size: 21rpx;
  color: #9aa2b1;
}

.hot__empty {
  display: block;
  padding: 20rpx 0;
  font-size: 22rpx;
  color: #9aa2b1;
}

/* ---------- 内联吉祥物 ---------- */
.chick {
  /* 固定在页面左下角，浮在热搜/结果之上，不占正文高度 */
  position: fixed;
  left: 20rpx;
  bottom: 170rpx;
  z-index: 20;
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 8rpx;
  min-width: 120rpx;
  min-height: 120rpx;
  padding: 12rpx;
  margin: -12rpx;
  touch-action: none;
}

.chick--dragging {
  opacity: 0.9;
}

.chick__bubble {
  max-width: 380rpx;
  padding: 8rpx 18rpx;
  border-radius: 14rpx;
  background: rgba(255, 255, 255, 0.94);
  border: 1rpx solid #f7e3ea;
  box-shadow: 0 6rpx 18rpx rgba(214, 51, 108, 0.08);
}

.chick__msg {
  font-size: 20rpx;
  line-height: 1.45;
  color: #7b6a72;
}

.chick--pressed .chick__egg {
  transform: scale(0.94);
  transition: transform 120ms ease;
}

.chick__examples {
  position: absolute;
  left: 0;
  bottom: calc(100% + 8rpx);
  width: 420rpx;
  padding: 16rpx 18rpx;
  border-radius: 16rpx;
  background: #ffffff;
  border: 1rpx solid #f7e3ea;
  box-shadow: 0 10rpx 28rpx rgba(214, 51, 108, 0.16);
  display: flex;
  flex-direction: column;
  gap: 10rpx;
  z-index: 30;
}

.chick__examples-title {
  font-size: 21rpx;
  font-weight: 600;
  color: #7b6a72;
}

.chick__example {
  padding: 10rpx 14rpx;
  border-radius: 12rpx;
  background: #fff6f9;
  font-size: 22rpx;
  color: #4e5969;
  line-height: 1.4;
}

.chick__examples-hint {
  font-size: 19rpx;
  color: #b0a0a6;
}

.chick__egg {
  position: relative;
  width: 112rpx;
  height: 100rpx;
  border-radius: 50% 50% 46% 46%;
  background: linear-gradient(180deg, #ffffff, #fff2f7);
  border: 2rpx solid #fbd9e5;
  box-shadow: 0 8rpx 20rpx rgba(214, 51, 108, 0.1);
  animation: chick-float 3s ease-in-out infinite;
}

.chick__face {
  position: absolute;
  left: 50%;
  top: 16rpx;
  transform: translateX(-50%);
  width: 88rpx;
  height: 64rpx;
  border-radius: 18rpx;
  background: #3b2a33;
}

.chick__eye {
  position: absolute;
  top: 20rpx;
  width: 12rpx;
  height: 16rpx;
  border-radius: 6rpx;
  background: #fff1f6;
}

.chick__eye--l {
  left: 24rpx;
}

.chick__eye--r {
  right: 24rpx;
}

.chick__mouth {
  position: absolute;
  left: 50%;
  bottom: 11rpx;
  transform: translateX(-50%);
  width: 18rpx;
  height: 8rpx;
  border: 3rpx solid #fff1f6;
  border-top: none;
  border-radius: 0 0 999rpx 999rpx;
  box-sizing: border-box;
}

.chick__wing {
  position: absolute;
  top: 42rpx;
  width: 24rpx;
  height: 36rpx;
  border-radius: 50%;
  background: #ffb3cd;
}

.chick__wing--l {
  left: -15rpx;
  transform: rotate(16deg);
}

.chick__wing--r {
  right: -15rpx;
  transform: rotate(-16deg);
}

.chick__feet {
  display: flex;
  gap: 18rpx;
  margin-top: -4rpx;
}

.chick__foot {
  width: 28rpx;
  height: 12rpx;
  border-radius: 999rpx;
  background: #ffb3cd;
}

.chick--thinking .chick__egg {
  animation: chick-tilt 2.2s ease-in-out infinite;
}

.chick--happy .chick__egg {
  animation: chick-bounce 0.7s ease-in-out infinite;
}

.chick--error .chick__egg {
  animation: chick-shake 0.45s ease-in-out 3;
}

.chick--empty .chick__egg {
  animation: chick-sway 2.4s ease-in-out infinite;
}

.chick--thinking .chick__eye {
  top: 30rpx;
  height: 6rpx;
  border-radius: 3rpx;
}

.chick--happy .chick__eye {
  height: 6rpx;
  border-radius: 6rpx 6rpx 0 0;
}

.chick--happy .chick__eye--l {
  transform: rotate(-18deg);
}

.chick--happy .chick__eye--r {
  transform: rotate(18deg);
}

.chick--happy .chick__mouth {
  width: 26rpx;
  height: 14rpx;
  border: none;
  background: #ff8fb8;
  border-radius: 999rpx;
}

.chick--empty .chick__eye {
  top: 32rpx;
  height: 5rpx;
  border-radius: 3rpx;
}

.chick--empty .chick__mouth {
  width: 20rpx;
  height: 4rpx;
  border: none;
  background: #fff1f6;
  border-radius: 3rpx;
}

.chick--fallback .chick__eye {
  top: 30rpx;
  height: 8rpx;
  border-radius: 4rpx;
}

.chick--error .chick__eye {
  width: 16rpx;
  height: 16rpx;
  border-radius: 2rpx;
  background: transparent;
}

.chick--error .chick__eye::before,
.chick--error .chick__eye::after {
  content: '';
  position: absolute;
  left: 0;
  top: 6rpx;
  width: 16rpx;
  height: 3rpx;
  border-radius: 2rpx;
  background: #fff1f6;
}

.chick--error .chick__eye::before {
  transform: rotate(45deg);
}

.chick--error .chick__eye::after {
  transform: rotate(-45deg);
}

@keyframes chick-float {
  0%,
  100% {
    transform: translateY(0);
  }
  50% {
    transform: translateY(-8rpx);
  }
}

@keyframes chick-tilt {
  0%,
  100% {
    transform: rotate(-3deg);
  }
  50% {
    transform: rotate(3deg);
  }
}

@keyframes chick-bounce {
  0%,
  100% {
    transform: translateY(0);
  }
  50% {
    transform: translateY(-14rpx);
  }
}

@keyframes chick-sway {
  0%,
  100% {
    transform: rotate(-4deg);
  }
  50% {
    transform: rotate(4deg);
  }
}

@keyframes chick-shake {
  0%,
  100% {
    transform: translateX(0);
  }
  25% {
    transform: translateX(-6rpx);
  }
  75% {
    transform: translateX(6rpx);
  }
}

</style>
