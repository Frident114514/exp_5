/**
 * 站内搜索与十大热搜 · 维护人：M05
 *
 * 契约：specs/contracts/m03-search-hot.md（M03，已合入 main）。
 *   POST /search/natural            自然语言/关键词检索（公开，登录可选）
 *   GET  /search/natural?q=...      同上，便于分享与回退
 *   GET  /search/hot                滚动 7 天 Top 10 热搜（公开）
 *   POST /search/entity-suggestions 菜品/老师候选（登录 USER，只读不自动写入）
 *
 * 模型不可用时服务端返回 engineMode=FALLBACK_KEYWORD 并继续返回真实检索结果，
 * 页面只展示 engineMode / fallbackReason 的提示，不自行重试模型。
 */

import { get, post } from './http.ts'
import { SEARCH_TIMEOUT, POST_SUGGESTION_TIMEOUT } from '../config/env.ts'
import type {
  EntitySuggestionResult,
  HotSearchResult,
  PostSuggestionResult,
  SearchContentType,
  SearchMode,
  SearchResult,
  SearchTargetType,
} from './types.ts'
import { PAGE_QUERY_DEFAULTS } from './types.ts'

export const SEARCH_ENDPOINTS = {
  natural: '/search/natural',
  hot: '/search/hot',
  entitySuggestions: '/search/entity-suggestions',
  postSuggestions: '/search/post-suggestions',
} as const

export interface NaturalSearchInput {
  query: string
  targetTypes?: SearchTargetType[]
  contentType?: SearchContentType
  page?: number
  pageSize?: number
  /** AUTO：模型理解 + 有界回退；KEYWORD：零模型调用，只做真实关键词检索。 */
  mode?: SearchMode
}

/** 查询串去首尾空白；空串不发请求（页面负责提示）。 */
export function normalizeSearchQuery(raw: string): string {
  return raw.trim()
}

/** 自然语言检索：模型只解析条件，结果始终来自本系统真实内容。 */
export function searchNatural(input: NaturalSearchInput): Promise<SearchResult> {
  const query = normalizeSearchQuery(input.query)
  if (query.length === 0) {
    throw new Error('请输入搜索内容')
  }
  const page = input.page && input.page >= 1 ? Math.floor(input.page) : PAGE_QUERY_DEFAULTS.page
  const pageSize = input.pageSize
    ? Math.min(PAGE_QUERY_DEFAULTS.maxPageSize, Math.max(1, Math.floor(input.pageSize)))
    : PAGE_QUERY_DEFAULTS.pageSize

  return post<SearchResult>(
    SEARCH_ENDPOINTS.natural,
    {
      query,
      targetTypes: input.targetTypes ?? ['POST', 'DISH', 'TEACHER'],
      contentType: input.contentType ?? 'ALL',
      page,
      pageSize,
      ...(input.mode ? { mode: input.mode } : {}),
    },
    { timeout: SEARCH_TIMEOUT },
  )
}

/** 纯关键词检索：明确传 mode=KEYWORD，保证零模型调用。 */
export function searchKeyword(query: string, page = 1, pageSize = PAGE_QUERY_DEFAULTS.pageSize): Promise<SearchResult> {
  const trimmed = normalizeSearchQuery(query)
  if (trimmed.length === 0) {
    throw new Error('请输入搜索内容')
  }
  return get<SearchResult>(
    SEARCH_ENDPOINTS.natural,
    { q: trimmed, page, pageSize, mode: 'KEYWORD' },
    { timeout: SEARCH_TIMEOUT },
  )
}

/** 十大热搜：公开接口，游客也可读取（但游客搜索不计入热度）。 */
export function getHotSearch(): Promise<HotSearchResult> {
  return get<HotSearchResult>(SEARCH_ENDPOINTS.hot)
}

/**
 * 文案润色与标签建议（只读、不自动采用）。
 * 模型不可用时服务端回退规则推荐；页面只展示建议，由用户点“采用”后才改动草稿。
 */
export function suggestPostText(
  text: string,
  existingTags: string[] = [],
  maxTags = 4,
  style = 'NATURAL',
  mediaIds: number[] = [],
): Promise<PostSuggestionResult> {
  const trimmed = text.trim()
  if (!trimmed && !mediaIds.length) {
    throw new Error('请填写想法或添加图片、视频')
  }
  return post<PostSuggestionResult>(SEARCH_ENDPOINTS.postSuggestions, {
    text: trimmed,
    existingTags,
    maxTags,
    style,
    ...(mediaIds.length ? { mediaIds } : {}),
  }, { timeout: POST_SUGGESTION_TIMEOUT })
}

/** 菜品/老师关联候选；必须由用户确认后随发帖/编辑提交，此处不做写入。 */
export function suggestEntities(
  text: string,
  targetTypes: Array<'DISH' | 'TEACHER'> = ['DISH', 'TEACHER'],
  maxSuggestions = 5,
): Promise<EntitySuggestionResult> {
  const trimmed = text.trim()
  if (trimmed.length === 0) {
    throw new Error('请先填写动态正文')
  }
  return post<EntitySuggestionResult>(SEARCH_ENDPOINTS.entitySuggestions, {
    text: trimmed,
    targetTypes,
    maxSuggestions,
  }, { timeout: SEARCH_TIMEOUT })
}
