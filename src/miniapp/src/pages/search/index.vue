<template>
  <view class="search">
    <!-- 搜索框：回车或点按钮触发；打开独立搜索页，不改变广场的筛选状态 -->
    <view class="frame">
      <CampusCover scene="search" title="探索校园" subtitle="找动态、菜品和老师">
        <view class="bar glass">
          <image class="lens" src="/static/campus/lens.png" />
          <input
            v-model="keyword"
            class="bar__input"
            type="text"
            confirm-type="search"
            placeholder="想找什么？试着问一句"
            placeholder-class="bar__placeholder"
            :maxlength="120"
            @confirm="onSearch"
          />
          <image v-if="keyword" class="bar__clear" role="button" aria-label="清除搜索" src="/static/campus/close.png" @tap="clearSearch" />
          <view class="bar__btn" hover-class="bar__btn--active" @tap="onSearch">搜索</view>
        </view>
      </CampusCover>
      <view class="content">
        <!-- 吉祥物：固定悬浮，可拖动改变位置（位置会记住）；轻点展示搜索示例，选中示例只填入搜索框 -->
        <view
          ref="mascot"
          class="chick"
          :class="['chick--' + mascotState, { 'chick--dragging': dragging, 'chick--pressed': pressed }]"
          :style="chickStyle"
          role="button"
          aria-label="打开搜索示例"
          :aria-expanded="showExamples ? 'true' : 'false'"
          @touchstart="onChickTouchStart"
          @touchmove.stop.prevent="onChickTouchMove"
          @touchend="onChickTouchEnd"
          @touchcancel="onChickCancel"
          @tap="onChickActivate"
        >
          <text class="chick__msg">{{ mascotMessage }}</text>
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

        <view v-if="showExamples" class="modal" @tap="showExamples = false">
          <view class="panel" @tap.stop>
            <view class="panel__head">试试这样问<image src="/static/campus/close.png" class="close" role="button" aria-label="关闭示例" @tap="showExamples = false" /></view>
            <view
              v-for="example in EXAMPLES"
              :key="example"
              class="chick__example"
              @tap.stop="pickExample(example)"
            >
              {{ example }}
            </view>
            <text class="chick__examples-hint">选择示例后可以修改，点“搜索”开始查找</text>
          </view>
        </view>

        <view v-if="status === 'loading'" class="search-state">
          <text class="search-state__text">正在查找…</text>
          <view class="search-state__cancel" @tap="cancelSearch">取消</view>
        </view>

        <StatePanel
          v-else-if="status === 'error'"
          variant="error"
          description="暂时无法搜索，请稍后再试。"
          action-text="重新搜索"
          @action="onSearch"
        />

        <template v-else-if="status === 'ready' && result">
          <StatePanel
            v-if="postCards.length === 0 && relatedItems.length === 0"
            variant="empty"
            title="暂时没找到相关内容"
            description="换个关键词试试"
            action-text="看看热搜"
            @action="backToHot"
          />

          <view v-else class="results">
            <view class="back-hot" @tap="backToHot">‹ 返回热搜</view>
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
            <view class="hot__title"><image class="fire" src="/static/campus/fire.png" />本周热搜</view>
            <text class="hot__window">{{ hotWeekText }}</text>
          </view>

          <view
            v-for="term in hot?.items || []"
            :key="term.rank"
            class="hot__row"
            hover-class="hot__row--active"
            @tap="onHotTerm(term.term)"
          >
            <text class="hot__rank" :class="'hot__rank--' + term.rank">{{ term.rank }}</text>
            <text class="hot__term">{{ term.term }}</text>
            <view class="hot__scale"><view class="hot__fill" :style="{ width: heatWidth(term.heatCount) }" /></view>
            <text class="hot__heat">{{ term.heatCount }}</text>
          </view>

          <text v-if="hotStatus === 'loading'" class="hot__empty">正在加载热搜…</text>
          <text v-else-if="hotStatus === 'error'" class="hot__empty" @tap="loadHot">热搜加载失败，点此重试</text>
          <text v-else-if="hot && hot.items.length === 0" class="hot__empty">本周还没有人搜索过内容</text>
        </view>

      </view>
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
// #ifdef H5
import { onMounted, onBeforeUnmount, type ComponentPublicInstance } from 'vue'
// #endif
import { onLoad, onResize, onShow } from '@dcloudio/uni-app'
import { consumeDetailChanged } from '@/utils/detailRefresh.ts'
import CampusCover from '@/components/CampusCover.vue'
import { openRoute } from '@/utils/navigate.ts'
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
  return start && end ? `${start.replace('-', '.')} – ${end.replace('-', '.')}` : '本周'
})

function heatWidth(count: number): string {
  return `${Math.min(100, 100 * count / Math.max(1, hot.value?.items[0]?.heatCount ?? 1))}%`
}

const showHot = computed(() => status.value === 'idle' || status.value === 'error')

const MAX_SUMMARY_LENGTH = 40
const TECHNICAL_SUMMARY_TERMS =
  /模型|检索|查询|候选|匹配|分数|接口|引擎|降级|提示词|请求参数|响应|堆栈|异常|步骤|engine|fallback|prompt|sql|http|json|trace|debug/i

function trimCodePoints(text: string, max: number): string {
  const chars = Array.from(text)
  return chars.length > max ? chars.slice(0, max).join('') : text
}

/** 只展示 displayText，限制最多 40 字。 */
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
  return cleanSummary(current.displayText)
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

const mascotMessage = computed(() => ({
  idle: '搜索示例', thinking: '查找中', happy: '搜索示例', empty: '换个问法', error: '搜索示例',
})[mascotState.value])

/* ---------------------------------------------------------------
 * 吉祥物拖拽：touchstart 记录起点，touchmove 换算成 fixed 的 left/top，
 * 位置存本地缓存，下次进入搜索页保持。拖动时禁止页面滚动，避免串动。
 * --------------------------------------------------------------- */
const MASCOT_POS_KEY = 'moments.mascot.position'
const MASCOT_SIZE = 76 // 约为吉祥物最大边长（px），用于边界收束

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
  return `position:fixed;left:${chickPos.value.x}px;top:${chickPos.value.y}px;right:auto;bottom:auto;`
})

function windowSize(): { width: number; height: number } {
  const info = uni.getSystemInfoSync()
  return { width: info.windowWidth, height: info.windowHeight }
}

function clampPosition(x: number, y: number): { x: number; y: number } {
  const size = windowSize()
  const maxX = Math.max(4, size.width - MASCOT_SIZE - 4)
  // 底部留出 tabBar 的高度，避免拖到导航栏下面
  const maxY = Math.max(8, size.height - MASCOT_SIZE - 8)
  return {
    x: Math.min(Math.max(x, 4), maxX),
    y: Math.min(Math.max(y, 8), maxY),
  }
}

/** 小程序 touch 事件在模板类型里是 Event，实际带 touches。 */
type DragPoint = Pick<Touch, 'clientX' | 'clientY' | 'pageY'>

function beginDrag(event: Event, point: DragPoint): void {
  pressed.value = true
  touchActive = true
  dragging.value = false
  movedDistance = 0
  // 保留手指在吉祥物内的落点，抓住边缘时不会跳到中心。
  const target = event.currentTarget as HTMLElement
  const rect = target.getBoundingClientRect?.()
  dragStart = {
    x: point.clientX, y: point.clientY,
    left: chickPos.value?.x ?? rect?.left ?? target.offsetLeft,
    top: chickPos.value?.y ?? rect?.top ?? (target.offsetTop - (point.pageY - point.clientY)),
  }
}

function moveDrag(point: DragPoint): void {
  if (!touchActive) return
  const dx = point.clientX - dragStart.x
  const dy = point.clientY - dragStart.y
  movedDistance = Math.max(movedDistance, Math.sqrt(dx * dx + dy * dy))
  if (movedDistance < 8) return
  dragging.value = true
  chickPos.value = clampPosition(dragStart.left + dx, dragStart.top + dy)
}

function onChickTouchStart(event: Event): void {
  const touch = (event as TouchEvent).touches[0]
  if (touch) beginDrag(event, touch)
}

function onChickTouchMove(event: Event): void {
  const touch = (event as TouchEvent).touches[0]
  if (touch) moveDrag(touch)
}

// #ifdef H5
// uni-app 包装的事件不保留 pointerId，桌面端在元素上监听原生指针事件。
const mascot = ref<ComponentPublicInstance | null>(null)
onMounted(() => mascot.value?.$el.addEventListener('pointerdown', onChickPointerDown))
onBeforeUnmount(() => mascot.value?.$el.removeEventListener('pointerdown', onChickPointerDown))

function onChickPointerDown(event: PointerEvent): void {
  // 触屏继续走 touch 链路。鼠标抓住后即使移出原位置也能拖动和释放。
  if (event.pointerType !== 'mouse' || event.button !== 0) return
  const element = event.currentTarget as HTMLElement
  element.setPointerCapture(event.pointerId)
  beginDrag(event, event)
  element.addEventListener('pointermove', moveDrag)
  element.addEventListener('lostpointercapture', () => {
    element.removeEventListener('pointermove', moveDrag)
    onChickTouchEnd()
  }, { once: true })
}
// #endif

function onChickCancel(): void {
  touchActive = false
  pressed.value = false
  dragging.value = false
  suppressActivateUntil = Date.now() + 450
}

function onChickTouchEnd(): void {
  if (!touchActive) return
  touchActive = false
  pressed.value = false
  const wasTap = movedDistance < 8
  dragging.value = false
  if (wasTap) {
    // 轻点由 touchend 触发展示示例；阻止随后合成的 click 再切换一次。
    // H5 等待合成的 tap/click，避免 touchend 后新弹出的示例被同一次点击选中。
    // #ifndef H5
    suppressActivateUntil = Date.now() + 450
    activateExamples()
    // #endif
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
  uni.hideKeyboard()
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
    // 忽略：读不到就用页头默认位置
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
  if (hotStatus.value === 'loading') return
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
  if (status.value === 'loading' && searchedKeyword.value === query) return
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
    if (response.items.length && !cards.length && response.items.every(item => item.targetType === 'POST')) {
      loadMoreError.value = '动态加载失败'
      return
    }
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
  if (!hot.value) void loadHot()
  result.value = null
  postCards.value = []
  relatedItems.value = []
  loadMoreError.value = ''
}

function clearSearch(): void {
  keyword.value = ''
  cancelSearch()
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
  cancelSearch()
  void loadHot()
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

function openDetail(postId: number): void {
  openRoute('detail', { postId })
}

function openItem(item: SearchItem): void {
  if (item.targetType === 'POST') {
    openDetail(item.targetId)
    return
  }
  openRoute('entity', { id: item.targetId })
}

onLoad((query) => {
  restoreChickPosition()
  const initial = typeof query?.q === 'string' ? query.q : ''
  if (initial.trim().length > 0) {
    keyword.value = initial
    void runSearch(initial)
  }
})

function keepMascotInView(): void {
  if (chickPos.value) chickPos.value = clampPosition(chickPos.value.x, chickPos.value.y)
}

onShow(() => {
  keepMascotInView()
  if (consumeDetailChanged() && !showHot.value) void runSearch(searchedKeyword.value)
  // 从榜单/其他入口带过来的待搜索词（tab 页无法通过 query 传参）
  let pending = ''
  try {
    pending = String(uni.getStorageSync(PENDING_SEARCH_KEY) || '')
  } catch {
    pending = ''
  }
  if (!pending) {
    if (showHot.value) void loadHot()
    return
  }
  try {
    uni.removeStorageSync(PENDING_SEARCH_KEY)
  } catch {
    // 忽略清理失败
  }
  onHotTerm(pending)
})

onResize(keepMascotInView)
</script>

<style lang="scss" scoped>
@import '../../styles/campus.scss';
.search { @include campus-page(860px); }
.bar { padding-right: 5px; }
.bar__input { flex: 1; min-width: 0; color: $ink; font-size: $body; height: 40px; }
.bar__clear { padding: 7px; width: 31px; height: 31px; box-sizing: border-box; }
.bar__btn { flex: none; background: $ink; color: $surface; font-size: $body; padding: 0 21px; line-height: 36px; border-radius: 24px; }
.bar__btn--active { opacity: .85; }
.search .frame { position: relative; }
.search .content { padding-top: 14px; padding-bottom: 36px; }
.search-state { text-align: center; padding: 60px 12px; font-size: 15px; }
.search-state__cancel, .back-hot, .results__more-link { color: $teal; font-size: $body; padding: 10px 0; }
.results, .related { display: flex; flex-direction: column; gap: 12px; }
.results__summary { font-size: $body; line-height: 1.7; overflow-wrap: anywhere; }
.results__list { display: grid; grid-template-columns: minmax(0,1fr); gap: 14px; }
@media (min-width: 760px) { .results__list { grid-template-columns: repeat(2, minmax(0, 1fr)); } }
.results__more { font-size: 13px; text-align: center; color: $muted; }
.related { @include panel; padding: 18px; }
.related__title { font-weight: bold; font-size: 17px; }
.related-item { display: flex; align-items: center; gap: 12px; padding: 12px 0; border-top: 1px solid $edge; font-size: $body; }
.related-item--active, .hot__row--active { background: $mist; }
.related-item__cover { height: 62px; width: 62px; border-radius: 12px; }
.related-item__body { flex: 1; min-width: 0; }
.related-item__head { display: flex; align-items: center; gap: 7px; }
.related-item__type { color: $teal; font-size: $small; }
.related-item__type--dish { color: $accent; }
.related-item__title { flex: 1; min-width: 0; font-weight: bold; overflow-wrap: anywhere; }
.related-item__excerpt { color: $muted; display: -webkit-box; -webkit-box-orient: vertical; -webkit-line-clamp: 2; overflow: hidden; }
.hot { @include panel; padding: 16px 18px 6px; }
.hot__head, .hot__title, .hot__row { display: flex; align-items: center; }
.hot__head { justify-content: space-between; margin-bottom: 7px; }
.hot__title { font-size: $heading; font-weight: 750; gap: 6px; }
.fire { width: 21px; height: 21px; }
.hot__window, .hot__heat { color: $muted; font-size: $small; font-variant-numeric: tabular-nums; }
.hot__row { min-height: 52px; gap: 10px; border-top: 1px solid $edge; }
.hot__rank { width: 22px; font: italic 750 17px Arial, sans-serif; text-align: center; color: #839394; }
.hot__rank--1 { color: #e6412f; }
.hot__rank--2 { color: #ee712b; }
.hot__rank--3 { color: #d89522; }
.hot__term { min-width: 0; flex: 1; font-size: 15px; line-height: 1.5; overflow: hidden; white-space: nowrap; text-overflow: ellipsis; }
.hot__scale { flex: 0 0 14%; height: 5px; border-radius: 3px; background: $mist; }
.hot__fill { height: 100%; background: #5ea99f; border-radius: 3px; }
.hot__row:nth-child(-n+4) .hot__fill { background: $coral; }
.hot__heat { min-width: 16px; text-align: right; }
.hot__empty { display: block; padding: 30px 0; text-align: center; color: $muted; font-size: $body; }
.modal { @include modal; }
.chick__example { background: $mist; color: $ink; margin-top: 14px; font-size: 15px; padding: 13px; border-radius: 12px; }
.chick__examples-hint { display: block; margin-top: 16px; font-size: 13px; color: $muted; }
/* ---------- 内联吉祥物 ---------- */
.chick {
  /* 固定在页面左下角，浮在热搜/结果之上，不占正文高度的旧方案会遮住热度。默认停在页头，用户拖走后固定。 */
  position: absolute;
  right: 8px;
  top: clamp(38px, 14vw, 106px);
  z-index: 20;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: flex-end;
  width: 76px;
  height: 76px;
  touch-action: none;
  user-select: none;
  cursor: grab;
}
.chick--dragging { opacity: .9; cursor: grabbing; }
.chick__msg { margin-bottom: 7px; padding: 2px 8px; font-size: 11px; line-height: 18px; background: $ink; color: white; border-radius: 10px; }
.chick--pressed .chick__egg {
  transform: scale(0.94);
  transition: transform 120ms ease;
}

.chick__egg {
  position: relative;
  width: 52px;
  height: 46px;
  border-radius: 50% 50% 46% 46%;
  background: linear-gradient(180deg, #ffffff, #ffdbac);
  border: 1px solid #ffc89a;
  box-shadow: 0 3px 8px rgba(10,58,56,.18);
  animation: chick-float 3s ease-in-out infinite;
}

.chick__face {
  position: absolute;
  left: 50%;
  top: 7px;
  transform: translateX(-50%);
  width: 40px;
  height: 29px;
  border-radius: 8px;
  background: #17393a;
}

.chick__eye {
  position: absolute;
  top: 9px;
  width: 6px;
  height: 7px;
  border-radius: 3px;
  background: #fff6e6;
}

.chick__eye--l {
  left: 11px;
}

.chick__eye--r {
  right: 11px;
}

.chick__mouth {
  position: absolute;
  left: 50%;
  bottom: 5px;
  transform: translateX(-50%);
  width: 8px;
  height: 4px;
  border: 1px solid #fff6e6;
  border-top: none;
  border-radius: 0 0 460px 460px;
  box-sizing: border-box;
}

.chick__wing {
  position: absolute;
  top: 19px;
  width: 11px;
  height: 17px;
  border-radius: 50%;
  background: #fa8a61;
}

.chick__wing--l {
  left: -7px;
  transform: rotate(16deg);
}

.chick__wing--r {
  right: -7px;
  transform: rotate(-16deg);
}

.chick__feet {
  display: flex;
  gap: 8px;
  margin-top: -2px;
}

.chick__foot {
  width: 13px;
  height: 6px;
  border-radius: 460px;
  background: #fa8a61;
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
  top: 14px;
  height: 3px;
  border-radius: 1px;
}

.chick--happy .chick__eye {
  height: 3px;
  border-radius: 3px 3px 0 0;
}

.chick--happy .chick__eye--l {
  transform: rotate(-18deg);
}

.chick--happy .chick__eye--r {
  transform: rotate(18deg);
}

.chick--happy .chick__mouth {
  width: 12px;
  height: 6px;
  border: none;
  background: #ffb277;
  border-radius: 460px;
}

.chick--empty .chick__eye {
  top: 15px;
  height: 2px;
  border-radius: 1px;
}

.chick--empty .chick__mouth {
  width: 9px;
  height: 2px;
  border: none;
  background: #fff6e6;
  border-radius: 1px;
}

.chick--fallback .chick__eye {
  top: 14px;
  height: 4px;
  border-radius: 2px;
}

.chick--error .chick__eye {
  width: 7px;
  height: 7px;
  border-radius: 1px;
  background: transparent;
}

.chick--error .chick__eye::before,
.chick--error .chick__eye::after {
  content: '';
  position: absolute;
  left: 0;
  top: 3px;
  width: 7px;
  height: 1px;
  border-radius: 1px;
  background: #fff6e6;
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
    transform: translateY(-4px);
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
    transform: translateY(-6px);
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
    transform: translateX(-3px);
  }
  75% {
    transform: translateX(3px);
  }
}

@media (prefers-reduced-motion: reduce) {
  .chick .chick__egg { animation: none; }
}

</style>
