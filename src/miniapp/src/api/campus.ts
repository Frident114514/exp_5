/**
 * 校园榜单与对象互动（M04，契约 specs/contracts/m04-campus-rankings.md）
 *
 *   GET  /rankings/posts/weekly[/{weekStart}]       动态周榜（十大热帖）
 *   GET  /rankings/campus?type&direction            菜品/老师红黑榜
 *   GET  /rankings/campus/history?type&month        月度快照
 *   PUT/DELETE /posts/{postId}/like                 动态点赞
 *   PUT/DELETE /posts/{postId}/campus-entities/{id} 帖子关联条目
 *   GET/POST /campus-entities                       条目列表/提交
 *   PUT/DELETE /campus-entities/{id}/like           条目点赞
 *   PUT  /campus-entities/{id}/rating               条目评分
 *   GET/POST /campus-entities/{id}/comments         条目评论
 */
import { del, get, post, put } from './http.ts'
import type { PageQuery, PageResult, RatingSummary } from './types.ts'

export type CampusEntityType = 'DISH' | 'TEACHER'
export type CampusDirection = 'RED' | 'BLACK'
export type CampusEntityStatus = 'PENDING' | 'APPROVED' | 'REJECTED'

export interface WeeklyPostRankItem {
  rank: number
  postId: number
  score: number
}

export interface WeeklyPostRank {
  weekStart: string
  weekEnd: string
  items: WeeklyPostRankItem[]
}

export interface CampusEntity {
  id: number
  type: CampusEntityType
  status: CampusEntityStatus
  name: string
  campus?: string | null
  cafeteria?: string | null
  floor?: string | null
  department?: string | null
  imageUrl?: string | null
  locationDescription?: string | null
  rating?: RatingSummary | null
  ratingCount?: number
  rankingEligible?: boolean
  likeCount?: number
  commentCount?: number
  liked?: boolean
  myRating?: number | null
}

export interface CampusRankItem {
  rank: number
  entity: CampusEntity
  contributionAverage: number
  ratingAverage: number | null
  ratingCount: number
  participantCount: number
  rankChange: number | null
}

export interface SubmitDishRequest {
  type: 'DISH'
  campus: string
  cafeteria: string
  floor: string
  name: string
  imageUrl?: string
  locationDescription?: string
}

export interface SubmitTeacherRequest {
  type: 'TEACHER'
  department: string
  name: string
}

export interface CampusComment {
  id: number
  content: string
  author?: { id: number; nickname: string } | null
  createdAt: string
}

export const CAMPUS_ENDPOINTS = {
  weekly: '/rankings/posts/weekly',
  campusRank: '/rankings/campus',
  campusHistory: '/rankings/campus/history',
  postLike: (postId: number) => `/posts/${postId}/like`,
  postEntity: (postId: number, entityId: number) => `/posts/${postId}/campus-entities/${entityId}`,
  entities: '/campus-entities',
  entity: (id: number) => `/campus-entities/${id}`,
  entityLike: (id: number) => `/campus-entities/${id}/like`,
  entityRating: (id: number) => `/campus-entities/${id}/rating`,
  entityComments: (id: number) => `/campus-entities/${id}/comments`,
  entityComment: (id: number, commentId: number) => `/campus-entities/${id}/comments/${commentId}`,
} as const

export function getWeeklyPostRank(weekStart?: string): Promise<WeeklyPostRank> {
  const path = weekStart ? `${CAMPUS_ENDPOINTS.weekly}/${weekStart}` : CAMPUS_ENDPOINTS.weekly
  return get<WeeklyPostRank>(path)
}

export function getCampusRank(
  type: CampusEntityType,
  direction: CampusDirection,
  query: PageQuery = {},
): Promise<PageResult<CampusRankItem>> {
  return get<PageResult<CampusRankItem>>(CAMPUS_ENDPOINTS.campusRank, {
    type,
    direction,
    page: query.page,
    pageSize: query.pageSize,
  })
}

export function getCampusRankHistory(
  type: CampusEntityType,
  month: string,
  query: PageQuery = {},
): Promise<PageResult<CampusRankItem>> {
  return get<PageResult<CampusRankItem>>(CAMPUS_ENDPOINTS.campusHistory, {
    type,
    month,
    page: query.page,
    pageSize: query.pageSize,
  })
}

export function likePost(postId: number): Promise<{ active: boolean }> {
  return put<{ active: boolean }>(CAMPUS_ENDPOINTS.postLike(postId))
}

export function unlikePost(postId: number): Promise<{ active: boolean }> {
  return del<{ active: boolean }>(CAMPUS_ENDPOINTS.postLike(postId))
}

export function linkPostEntity(postId: number, entityId: number): Promise<{ active: boolean }> {
  return put<{ active: boolean }>(CAMPUS_ENDPOINTS.postEntity(postId, entityId))
}

export function unlinkPostEntity(postId: number, entityId: number): Promise<{ active: boolean }> {
  return del<{ active: boolean }>(CAMPUS_ENDPOINTS.postEntity(postId, entityId))
}

export function listCampusEntities(
  type: CampusEntityType,
  query: PageQuery = {},
): Promise<PageResult<CampusEntity>> {
  return get<PageResult<CampusEntity>>(CAMPUS_ENDPOINTS.entities, {
    type,
    page: query.page,
    pageSize: query.pageSize,
  })
}

export function getCampusEntity(id: number): Promise<CampusEntity> {
  return get<CampusEntity>(CAMPUS_ENDPOINTS.entity(id))
}

export function submitCampusEntity(input: SubmitDishRequest | SubmitTeacherRequest): Promise<{ id: number; status: CampusEntityStatus }> {
  return post<{ id: number; status: CampusEntityStatus }>(CAMPUS_ENDPOINTS.entities, input)
}

export function likeEntity(id: number): Promise<{ active: boolean }> {
  return put<{ active: boolean }>(CAMPUS_ENDPOINTS.entityLike(id))
}

export function unlikeEntity(id: number): Promise<{ active: boolean }> {
  return del<{ active: boolean }>(CAMPUS_ENDPOINTS.entityLike(id))
}

export function rateEntity(id: number, score: number): Promise<{ score: number; rating: RatingSummary }> {
  return put<{ score: number; rating: RatingSummary }>(CAMPUS_ENDPOINTS.entityRating(id), { score })
}

export function listEntityComments(id: number, query: PageQuery = {}): Promise<PageResult<CampusComment>> {
  return get<PageResult<CampusComment>>(CAMPUS_ENDPOINTS.entityComments(id), {
    page: query.page,
    pageSize: query.pageSize,
  })
}

export function createEntityComment(id: number, content: string): Promise<CampusComment> {
  return post<CampusComment>(CAMPUS_ENDPOINTS.entityComments(id), { content })
}

export function deleteEntityComment(id: number, commentId: number): Promise<{ deleted: boolean }> {
  return del<{ deleted: boolean }>(CAMPUS_ENDPOINTS.entityComment(id, commentId))
}
