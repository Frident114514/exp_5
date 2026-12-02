/**
 * 评分接口（M07 第二周）
 *
 * 契约：`PUT /posts/{postId}/rating`，请求体 `{ score }`（1–5 的 JSON 整数），
 * 返回 `{ score, rating: { average, count } }`；再次提交为修改评分。
 * 见 specs/contracts/interaction-module.md 与 api.md U05。
 */
import { put } from './http.ts'
import type { RatingResult } from './types.ts'
import { clampScore } from '../utils/interaction.ts'

export async function submitRating(postId: number, score: number): Promise<RatingResult> {
  const safeScore = clampScore(score)
  if (!safeScore) {
    throw new Error('评分必须是 1–5 的整数')
  }
  return put<RatingResult>('/posts/' + postId + '/rating', { score: safeScore })
}
