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
import type { Comment, MyPostStats, PageQuery, PageResult, PostRatingResult } from './types.ts'

export function ratePost(postId: number, score: number): Promise<PostRatingResult> {
  return put<PostRatingResult>(`/posts/${postId}/rating`, { score })
}

export function listPostComments(postId: number, query: PageQuery = {}): Promise<PageResult<Comment>> {
  return get<PageResult<Comment>>(`/posts/${postId}/comments`, {
    page: query.page,
    pageSize: query.pageSize,
  })
}

export interface AddPostCommentOptions {
  /** 已上传且尚未占用的评论图片媒体 ID，最多 3 个。 */
  imageIds?: number[]
  /** 1–64 位字母数字或 ._-；相同请求键重试不会重复创建评论。 */
  clientRequestId?: string
}

export function addPostComment(
  postId: number,
  content: string,
  options: AddPostCommentOptions = {},
): Promise<Comment> {
  const imageIds = Array.isArray(options.imageIds)
    ? options.imageIds.filter((id) => Number.isInteger(id) && id > 0)
    : []
  if (imageIds.length > 3) {
    return Promise.reject(new Error('最多选择三张图片'))
  }
  return post<Comment>(`/posts/${postId}/comments`, {
    content,
    ...(imageIds.length > 0 ? { imageIds } : {}),
    ...(options.clientRequestId ? { clientRequestId: options.clientRequestId } : {}),
  })
}

export function deletePostComment(postId: number, commentId: number): Promise<{ deleted: boolean }> {
  return del<{ deleted: boolean }>(`/posts/${postId}/comments/${commentId}`)
}

/** 本人累计有效互动与成就；只读当前登录用户，不能传 userId。 */
export function getMyPostStats(): Promise<MyPostStats> {
  return get<MyPostStats>('/users/me/post-stats')
}
