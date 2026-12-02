/**
 * 评论接口（M07 第二周）
 *
 * 契约：
 *   - `GET /posts/{postId}/comments?page=&pageSize=` 公开，返回 items/page/pageSize/total；
 *     每项 `id/author/content/createdAt`，按 createdAt DESC, id DESC。
 *   - `POST /posts/{postId}/comments` 需登录，请求 `{ content }`，返回 `id/author/createdAt`（不含正文）。
 * 见 specs/contracts/interaction-module.md。
 */
import { get, post } from './http.ts'
import { DEFAULT_PAGE_SIZE } from '../config/env.ts'
import type { Comment, CreatedComment, PageResult } from './types.ts'

export interface CommentListQuery {
  page?: number
  pageSize?: number
}

/** 契约：page 从 1 开始，pageSize 1–50。 */
export function normalizeCommentPage(query: CommentListQuery = {}): { page: number; pageSize: number } {
  const rawPage = Number(query.page ?? 1)
  const rawPageSize = Number(query.pageSize ?? DEFAULT_PAGE_SIZE)
  const page = Number.isFinite(rawPage) && rawPage >= 1 ? Math.floor(rawPage) : 1
  const pageSize = Number.isFinite(rawPageSize)
    ? Math.min(50, Math.max(1, Math.floor(rawPageSize)))
    : DEFAULT_PAGE_SIZE
  return { page, pageSize }
}

export function listComments(
  postId: number,
  query: CommentListQuery = {},
): Promise<PageResult<Comment>> {
  const { page, pageSize } = normalizeCommentPage(query)
  return get<PageResult<Comment>>('/posts/' + postId + '/comments', { page, pageSize })
}

export function createComment(postId: number, content: string): Promise<CreatedComment> {
  return post<CreatedComment>('/posts/' + postId + '/comments', { content })
}
