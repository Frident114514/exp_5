/**
 * 动态互动接口 · 维护人：M05（第 4 周接入 M04 契约）
 *
 *   PUT    /posts/{postId}/rating              评分/改分（1–5 整数）
 *   GET    /posts/{postId}/comments            评论分页（createdAt DESC, id DESC）
 *   POST   /posts/{postId}/comments            发表评论（1–500 字）
 *   DELETE /posts/{postId}/comments/{commentId} 删除本人评论（作者/管理员按后端约定）
 *
 * 点赞接口在 api/campus.ts（likePost / unlikePost）。
 */
import { del, get, post, put } from './http.ts'
import type { Comment, PageQuery, PageResult, PostRatingResult } from './types.ts'

export function ratePost(postId: number, score: number): Promise<PostRatingResult> {
  return put<PostRatingResult>(`/posts/${postId}/rating`, { score })
}

export function listPostComments(postId: number, query: PageQuery = {}): Promise<PageResult<Comment>> {
  return get<PageResult<Comment>>(`/posts/${postId}/comments`, {
    page: query.page,
    pageSize: query.pageSize,
  })
}

export function addPostComment(postId: number, content: string): Promise<Comment> {
  return post<Comment>(`/posts/${postId}/comments`, { content })
}

export function deletePostComment(postId: number, commentId: number): Promise<{ deleted: boolean }> {
  return del<{ deleted: boolean }>(`/posts/${postId}/comments/${commentId}`)
}
