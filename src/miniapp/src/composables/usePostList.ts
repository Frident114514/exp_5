import { computed, ref } from 'vue'
import { postsApi } from '../api/posts.ts'
import type { PostListQuery, PostsApi } from '../api/posts.ts'
import { describeError } from '../api/errors.ts'
import { applyPage, createFeed, isFeedEmpty } from '../utils/feed.ts'
import type { FeedState } from '../utils/feed.ts'
import type { PostSummary } from '../api/types.ts'
import { DEFAULT_PAGE_SIZE } from '../config/env.ts'

export type ListStatus = 'idle' | 'loading' | 'ready' | 'error'

/** 只取列表能力，便于测试注入假接口。 */
export type PostListSource = Pick<PostsApi, 'list'>

/**
 * 广场列表的加载状态机（M07 第二周）。
 *
 * 第二周在原有“首次加载 / 下拉刷新 / 触底分页”上补齐两条：
 *   1. 记住当前筛选条件，触底分页和下拉刷新都复用同一组 from/to/tag，
 *      避免切换条件后把旧条件的第二页拼到新列表上；
 *   2. 切换条件一律走 loadFirstPage（重置页码与列表），不允许继续 loadNextPage。
 *
 * requestToken 用于丢弃过期响应：刷新或重新加载时自增，
 * 旧请求返回后即使成功也不会覆盖新数据（对应“快速连续切换”的竞态要求）。
 */
export function usePostList(
  pageSize: number = DEFAULT_PAGE_SIZE,
  source: PostListSource = postsApi,
) {
  const feed = ref<FeedState<PostSummary>>(createFeed<PostSummary>(pageSize))
  const status = ref<ListStatus>('loading')
  const errorMessage = ref('')
  const loadingMore = ref(false)
  const loadMoreError = ref('')
  /** 当前生效的筛选条件（不含分页），分页与刷新都以它为准。 */
  const query = ref<PostListQuery>({})
  let requestToken = 0

  const items = computed(() => feed.value.items)
  const total = computed(() => feed.value.total)
  const hasMore = computed(() => feed.value.hasMore)
  const isEmpty = computed(() => status.value === 'ready' && isFeedEmpty(feed.value))
  const isFirstLoading = computed(() => status.value === 'loading' && feed.value.items.length === 0)

  /** 切换筛选、进入页面、重试都调用这里：页码回到 1，列表整体替换。 */
  async function loadFirstPage(next: PostListQuery = {}): Promise<void> {
    const token = ++requestToken
    query.value = { ...next }
    status.value = 'loading'
    errorMessage.value = ''
    loadMoreError.value = ''
    loadingMore.value = false
    try {
      const result = await source.list({ ...query.value, page: 1, pageSize })
      if (token !== requestToken) return
      feed.value = applyPage(createFeed<PostSummary>(pageSize), result)
      status.value = 'ready'
    } catch (error) {
      if (token !== requestToken) return
      errorMessage.value = describeError(error)
      status.value = 'error'
    }
  }

  async function loadNextPage(): Promise<void> {
    if (loadingMore.value || !feed.value.hasMore || status.value !== 'ready') return
    const token = requestToken
    loadingMore.value = true
    loadMoreError.value = ''
    try {
      // 关键：分页必须带上当前筛选条件，否则第二页会退化成全量列表。
      const result = await source.list({
        ...query.value,
        page: feed.value.page + 1,
        pageSize: feed.value.pageSize,
      })
      if (token !== requestToken) return
      feed.value = applyPage(feed.value, result)
    } catch (error) {
      if (token !== requestToken) return
      loadMoreError.value = describeError(error)
    } finally {
      loadingMore.value = false
    }
  }

  /** 下拉刷新沿用当前筛选，不会悄悄清空条件。 */
  async function refresh(): Promise<void> {
    await loadFirstPage({ ...query.value })
  }

  return {
    feed,
    query,
    status,
    items,
    total,
    hasMore,
    isEmpty,
    isFirstLoading,
    errorMessage,
    loadingMore,
    loadMoreError,
    loadFirstPage,
    loadNextPage,
    refresh,
  }
}
