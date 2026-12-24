/**
 * 兴趣目录与每周好友推荐 · 维护人：M05
 *
 * 契约：specs/contracts/m01-interests-recommendations.md（M01，已合入 main，迁移 V7）。
 *   GET /interests                        固定兴趣目录（40 项，最多选 12）
 *   GET/PUT /users/me/interests            本人兴趣（整体替换）
 *   GET/PUT /users/me/recommendation-settings 两个独立开关（整体替换，即时生效）
 *   GET /friends/recommendations           每自然周最多 5 人，含共同好友数与标签相似度
 *
 * 仅 ACTIVE 普通用户可用，ADMIN 返回 403；所有接口都要求登录。
 * 关闭“接收好友推荐”时服务端返回空列表且 generatedAt 为 null，不触发生成。
 */

import { del, get, put } from './http.ts'
import type {
  FriendRecommendationResult,
  InterestCatalog,
  InterestSelection,
  RecommendationSettings,
} from './types.ts'

export const INTEREST_ENDPOINTS = {
  catalog: '/interests',
  mine: '/users/me/interests',
  settings: '/users/me/recommendation-settings',
  recommendations: '/friends/recommendations',
} as const

/** 最多可选兴趣数；以服务端 catalog.maxSelected 为准，这里是兜底常量。 */
export const MAX_INTEREST_SELECTION = 12

/** 固定兴趣目录：items 含 id/name/category，按分类展示由页面负责。 */
export function getInterestCatalog(): Promise<InterestCatalog> {
  return get<InterestCatalog>(INTEREST_ENDPOINTS.catalog)
}

/** 本人已选兴趣；未设置时为空数组。 */
export function getMyInterests(): Promise<InterestSelection> {
  return get<InterestSelection>(INTEREST_ENDPOINTS.mine)
}

/** 让缓存的广场推荐页在保存成功后重新读取服务端本周结果。 */
export let interestRevision = 0

/** 整体替换本人兴趣；空数组表示清空。 */
export async function saveMyInterests(tagIds: number[]): Promise<InterestSelection> {
  const result = await put<InterestSelection>(INTEREST_ENDPOINTS.mine, { tagIds })
  interestRevision++
  return result
}

/** 读取两个推荐开关；未设置时服务端默认均为 true。 */
export function getRecommendationSettings(): Promise<RecommendationSettings> {
  return get<RecommendationSettings>(INTEREST_ENDPOINTS.settings)
}

/** 两个字段均必填，整体替换；成功后即时生效。 */
export function saveRecommendationSettings(settings: RecommendationSettings): Promise<RecommendationSettings> {
  return put<RecommendationSettings>(INTEREST_ENDPOINTS.settings, {
    receiveRecommendations: settings.receiveRecommendations,
    allowBeingRecommended: settings.allowBeingRecommended,
  })
}

/** 本周好友推荐名单；关闭接收时 items 为空、generatedAt 为 null。 */
export function getFriendRecommendations(): Promise<FriendRecommendationResult> {
  return get<FriendRecommendationResult>(INTEREST_ENDPOINTS.recommendations)
}

/** 拒绝本周已展示的候选：本周不再出现，且不立即补位。 */
export function rejectRecommendation(userId: number): Promise<null> {
  return del<null>(`${INTEREST_ENDPOINTS.recommendations}/${userId}`)
}
