import { createClient } from './client.ts'
import type { ApiClient } from './client.ts'
import { DEFAULT_PAGE_SIZE, REQUEST_TIMEOUT, resolveApiBaseUrl } from '../config/env.ts'
import { authTransport } from './transport.ts'
import type { Comment, PageResult, RatingResult } from './types.ts'

export interface InteractionApi {
  comments(postId: number, page?: number, pageSize?: number): Promise<PageResult<Comment>>
  rate(postId: number, score: number): Promise<RatingResult>
  addComment(postId: number, content: string): Promise<Comment>
}

function pageValue(value: number | undefined, fallback: number, max: number): number {
  const parsed = Number(value ?? fallback)
  if (!Number.isFinite(parsed)) return fallback
  return Math.min(max, Math.max(1, Math.floor(parsed)))
}

export function createInteractionApi(client: ApiClient): InteractionApi {
  return {
    comments(postId, page = 1, pageSize = DEFAULT_PAGE_SIZE) {
      return client.get<PageResult<Comment>>(`/posts/${postId}/comments`, {
        query: {
          page: pageValue(page, 1, Number.MAX_SAFE_INTEGER),
          pageSize: pageValue(pageSize, DEFAULT_PAGE_SIZE, 50),
        },
      })
    },
    rate(postId, score) {
      return client.put<RatingResult>(`/posts/${postId}/rating`, { score })
    },
    addComment(postId, content) {
      return client.post<Comment>(`/posts/${postId}/comments`, { content })
    },
  }
}

const defaultClient = createClient({
  baseUrl: resolveApiBaseUrl(),
  transport: authTransport,
  timeout: REQUEST_TIMEOUT,
})

export const interactionApi = createInteractionApi(defaultClient)
