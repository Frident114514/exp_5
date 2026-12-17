import { createClient } from './client.ts'
import type { ApiClient } from './client.ts'
import { DEFAULT_PAGE_SIZE, REQUEST_TIMEOUT, resolveApiBaseUrl } from '../config/env.ts'
import { authTransport } from './transport.ts'
import type { AidStatus, FeedSort, PageResult, PostDetail, PostKind, PostSummary } from './types.ts'

/**
 * 公开动态列表查询参数。
 *
 * 基础字段来自 specs/contracts/api.md；筛选字段来自 M02 第三周契约
 * （origin/feature/m02-week3 的 specs/contracts/m02-week3-feed.md）：
 *   - `sort`：推荐 RECOMMENDED / 最新 LATEST / 最热 HOT，默认 LATEST；
 *   - `kind`：NORMAL / HELP / HELP_WANTED / LOST_FOUND；
 *   - `aidStatus`：仅 `kind=HELP` 时生效（未解决 UNRESOLVED / 已解决 RESOLVED）；
 *   - `friendsOnly`：只看好友动态，需登录；
 *   - `pendingParticipation`：待参与，仅包含已公开、未截止、仍有名额的预约；
 *   - `unresolved`：等价于 `kind=HELP&aidStatus=UNRESOLVED`，与待参与同开会空。
 *
 * 这些参数在 M02 分支合入 main 前由服务端忽略或返回 400，页面需按“待联调”处理。
 */
export interface PostListQuery {
  page?: number
  pageSize?: number
  /** YYYY-MM-DD 的北京时间自然日，包含起止日期。 */
  from?: string
  to?: string
  /** 单个标签；与日期同时存在时取交集。 */
  tag?: string
  sort?: FeedSort
  kind?: PostKind
  aidStatus?: AidStatus
  /** 预约/互助业务状态；须与 kind 匹配，不匹配由服务端返回 400。 */
  businessStatus?: string
  friendsOnly?: boolean
  pendingParticipation?: boolean
  unresolved?: boolean
}

export interface PostsApi {
  list(query?: PostListQuery): Promise<PageResult<PostSummary>>
  detail(postId: number): Promise<PostDetail>
}

/** 契约限制：page 从 1 开始，pageSize 默认 10、最大 50（contracts/api.md 第 13 行）。 */
export function normalizePageQuery(query: PostListQuery = {}): { page: number; pageSize: number } {
  const rawPage = Number(query.page ?? 1)
  const rawPageSize = Number(query.pageSize ?? DEFAULT_PAGE_SIZE)
  const page = Number.isFinite(rawPage) && rawPage >= 1 ? Math.floor(rawPage) : 1
  const pageSize = Number.isFinite(rawPageSize)
    ? Math.min(50, Math.max(1, Math.floor(rawPageSize)))
    : DEFAULT_PAGE_SIZE
  return { page, pageSize }
}

/** 布尔筛选只在开启时传给服务端，默认关闭时保持 URL 干净。 */
function flag(value: boolean | undefined): 'true' | undefined {
  return value ? 'true' : undefined
}

export function createPostsApi(client: ApiClient): PostsApi {
  return {
    list(query: PostListQuery = {}) {
      const { page, pageSize } = normalizePageQuery(query)
      return client.get<PageResult<PostSummary>>('/posts', {
        query: {
          page,
          pageSize,
          from: query.from,
          to: query.to,
          tag: query.tag,
          sort: query.sort,
          kind: query.kind,
          aidStatus: query.aidStatus,
          businessStatus: query.businessStatus,
          friendsOnly: flag(query.friendsOnly),
          pendingParticipation: flag(query.pendingParticipation),
          unresolved: flag(query.unresolved),
        },
      })
    },
    detail(postId: number) {
      return client.get<PostDetail>('/posts/' + postId)
    },
  }
}

const defaultClient = createClient({ baseUrl: resolveApiBaseUrl(), transport: authTransport, timeout: REQUEST_TIMEOUT })

export const postsApi: PostsApi = createPostsApi(defaultClient)
