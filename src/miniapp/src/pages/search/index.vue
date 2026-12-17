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

    <view v-if="intentHint" class="hint">{{ intentHint }}</view>
    <view v-if="fallbackHint" class="hint hint--warn">{{ fallbackHint }}</view>

    <!-- 吉祥物：固定悬浮，可拖动改变位置（位置会记住）；轻点展示搜索示例，选中示例只填入搜索框 -->
    <view
      class="chick"
      :class="['chick--' + mascotState, { 'chick--dragging': dragging, 'chick--pressed': pressed }]"
      :style="chickStyle"
      @touchstart="onChickTouchStart"
      @touchmove.stop="onChickTouchMove"
      @touchend="onChickTouchEnd"
      @touchcancel="onChickTouchEnd"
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

    <StatePanel
      v-if="status === 'loading'"
      variant="loading"
      description="正在理解你的搜索…"
    />

    <StatePanel
      v-else-if="status === 'error'"
      variant="error"
      :description="errorMessage"
      action-text="重新搜索"
      @action="onSearch"
    />

    <template v-else-if="status === 'ready' && result">
      <StatePanel
        v-if="result.items.length === 0"
        variant="empty"
        :title="result.emptyMessage || '没有找到相关内容'"
        description="换个说法试试；也可以从下面的热搜里挑一个"
        action-text="看看热搜"
        @action="backToHot"
      />

      <view v-else class="results">
        <view class="results__head">
          <text class="results__total">共 {{ result.total }} 条结果</text>
          <text class="results__mode">模型解析 · {{ modeText }}</text>
        </view>

        <view
          v-for="item in result.items"
          :key="item.targetType + '-' + item.targetId"
          class="hit"
          hover-class="hit--active"
          @tap="openItem(item)"
        >
          <image v-if="item.coverUrl" class="hit__cover" :src="coverSrc(item.coverUrl)" mode="aspectFill" />
          <view class="hit__body">
            <view class="hit__top">
              <text class="hit__type" :class="'hit__type--' + item.targetType.toLowerCase()">
                {{ typeText(item.targetType) }}
              </text>
              <text v-if="item.matchReason" class="hit__reason">{{ item.matchReason }}</text>
            </view>
            <text class="hit__title">{{ item.title || '（无标题）' }}</text>
            <text v-if="item.excerpt" class="hit__excerpt">{{ item.excerpt }}</text>
            <view class="hit__meta">
              <text class="hit__author">{{ item.author?.nickname || '匿名用户' }}</text>
              <text class="hit__time">{{ timeText(item.createdAt) }}</text>
            </view>
            <TagRow v-if="item.tags.length" :tags="item.tags" />
          </view>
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
  </view>
</template>

<script setup lang="ts">
/**
 * 独立搜索页 · 维护人：M05
 *
 * 契约：M03 `specs/contracts/m03-search-hot.md`
 *   - POST /search/natural：自然语言检索，返回本系统真实内容与匹配理由；
 *     模型失败时服务端回退 `FALLBACK_KEYWORD`，页面只做提示，不重复调用模型；
 *   - GET /search/hot：滚动 7 天 Top 10，游客可看，游客搜索不计热度；
 *   - 结果项带 `openPath`，但前端仍用自家路由表拼详情地址，避免契约示例路径
 *     （`/pages/post/detail?id=`）与实际路由（`/pages/detail/index?id=`）不一致。
 *
 * 菜品/老师目录要等 M02/M04 的共享对象表合入，当前只有 POST 结果可跳转详情。
 */
import { computed, ref } from 'vue'
import { onLoad, onShow } from '@dcloudio/uni-app'
import StatePanel from '@/components/StatePanel.vue'
import TagRow from '@/components/TagRow.vue'
import { describeError } from '@/api/errors.ts'
import { getHotSearch, searchNatural } from '@/api/search.ts'
import type { HotSearchResult, SearchItem, SearchResult } from '@/api/types.ts'
import { absoluteMediaUrl } from '@/config/env.ts'
import { formatDateTime } from '@/utils/format.ts'
import { toastInfo } from '@/utils/feedback.ts'

type PanelStatus = 'idle' | 'loading' | 'ready' | 'error'

const keyword = ref('')
const status = ref<PanelStatus>('idle')
const errorMessage = ref('')
const result = ref<SearchResult | null>(null)
const hot = ref<HotSearchResult | null>(null)
const hotStatus = ref<PanelStatus>('idle')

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

const modeText = computed(() => {
  if (!result.value) return ''
  return result.value.engineMode === 'FALLBACK_KEYWORD' ? '关键词回退' : '模型理解'
})

const fallbackHint = computed(() => {
  if (!result.value || result.value.engineMode !== 'FALLBACK_KEYWORD') return ''
  const reason = result.value.fallbackReason || '模型暂不可用'
  return `已回退关键词检索（${reason}），结果仍只来自本系统公开内容`
})

type MascotState = 'idle' | 'thinking' | 'happy' | 'empty' | 'fallback' | 'error'

/** 吉祥物状态直接映射搜索链路，不额外发请求。 */
const mascotState = computed<MascotState>(() => {
  if (status.value === 'loading') return 'thinking'
  if (status.value === 'error') return 'error'
  if (status.value === 'ready' && result.value) {
    if (result.value.items.length === 0) return 'empty'
    if (result.value.engineMode === 'FALLBACK_KEYWORD') return 'fallback'
    return 'happy'
  }
  return 'idle'
})

const mascotMessage = computed(() => {
  switch (mascotState.value) {
    case 'thinking':
      return '正在理解你的问题…'
    case 'error':
      return '连接出了点问题，再试一次？'
    case 'empty':
      return '没找到相关内容，换个说法试试'
    case 'fallback':
      return '模型打盹了，先用关键词帮你找'
    case 'happy':
      return `找到 ${result.value?.total ?? 0} 条真实内容`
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
  dragging.value = true
  movedDistance = 0
  const size = windowSize()
  const current = chickPos.value ?? { x: 14, y: size.height - 250 }
  dragStart = { x: touch.clientX, y: touch.clientY, left: current.x, top: current.y }
}

function onChickTouchMove(event: Event): void {
  if (!dragging.value) return
  const touch = firstTouch(event)
  if (!touch) return
  const dx = touch.clientX - dragStart.x
  const dy = touch.clientY - dragStart.y
  movedDistance = Math.max(movedDistance, Math.sqrt(dx * dx + dy * dy))
  if (movedDistance < 8) return
  chickPos.value = clampPosition(dragStart.left + dx, dragStart.top + dy)
}

function onChickTouchEnd(): void {
  if (!dragging.value) return
  pressed.value = false
  dragging.value = false
  if (movedDistance < 8) {
    // 轻点：展示示例问题，不触发搜索也不调用模型
    showExamples.value = !showExamples.value
    return
  }
  try {
    uni.setStorageSync(MASCOT_POS_KEY, chickPos.value)
  } catch {
    // 存储失败只影响下次记忆，不影响本次拖动
  }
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

/** 把模型解析出的条件翻译成一行人话，便于用户判断检索是否符合预期。 */
const intentHint = computed(() => {
  const intent = result.value?.parsedIntent
  if (!intent) return ''
  const parts: string[] = []
  if (intent.keyword) parts.push(`关键词「${intent.keyword}」`)
  if (intent.tag) parts.push(`标签「${intent.tag}」`)
  if (intent.dateFrom || intent.dateTo) parts.push(`日期 ${intent.dateFrom || '不限'} ~ ${intent.dateTo || '不限'}`)
  if (intent.contentType && intent.contentType !== 'ALL') {
    const map: Record<string, string> = { TEXT: '纯文字', IMAGE: '图片', VIDEO: '视频' }
    parts.push(map[intent.contentType] || intent.contentType)
  }
  return parts.length ? `按 ${parts.join(' · ')} 检索` : ''
})

function typeText(type: SearchItem['targetType']): string {
  return type === 'POST' ? '动态' : type === 'DISH' ? '菜品' : '老师'
}

function timeText(value: string): string {
  return formatDateTime(value) || ''
}

function coverSrc(url: string): string {
  return absoluteMediaUrl(url)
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
  status.value = 'loading'
  errorMessage.value = ''
  result.value = null
  try {
    const response = await searchNatural({ query })
    if (token !== searchToken) return
    result.value = response
    status.value = 'ready'
  } catch (error) {
    if (token !== searchToken) return
    errorMessage.value = describeError(error)
    status.value = 'error'
  }
}

function onSearch(): void {
  void runSearch(keyword.value)
}

function onHotTerm(term: string): void {
  keyword.value = term
  void runSearch(term)
}

function backToHot(): void {
  status.value = 'idle'
  result.value = null
  errorMessage.value = ''
}

function openItem(item: SearchItem): void {
  if (item.targetType === 'POST') {
    uni.navigateTo({ url: '/pages/detail/index?id=' + item.targetId })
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

.results {
  margin-top: 24rpx;
  display: flex;
  flex-direction: column;
  gap: 18rpx;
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
  padding: 0;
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
