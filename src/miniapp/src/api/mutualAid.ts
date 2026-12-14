/**
 * 校园互助：求助 / 缺人 / 失物 · 维护人：M05（页面）
 *
 * 契约：origin/feature/wy-week3-mutual-aid 的 specs/contracts/mutual-aid-module.md（M07）。
 * 该分支尚未合入 main，且依赖 M06 预约模块（V8/V9 迁移），页面调用前先确认分支已合入。
 *
 *   GET   /mutual-aid/posts/{postId}        聚合状态：分类、业务状态、人数、缺口、可执行动作
 *   POST  /mutual-aid/posts/statuses        批量取状态（列表用，最多 100 条）
 *   PATCH /mutual-aid/posts/{postId}/status 失物 RESOLVE/CLOSE（仅作者、终态不可重开）
 *   GET   /help-requests/{postId}           求助状态
 *   PATCH /help-requests/{postId}/status    求助 RESOLVE（仅作者，已解决不可重开）
 *   POST  /appointments/{id}/attendance     缺人“已到位”（仅已通过报名者，幂等）
 *
 * 发布互助动态仍走 `POST /posts`（body 增加 kind），不在此模块重复实现。
 */

import { get, patch, post } from './http.ts'
import type { MutualAidStatusView, PageQuery, PageResult } from './types.ts'

export type LostFoundAction = 'RESOLVE' | 'CLOSE'

export interface HelpRequestView {
  postId: number
  status: 'UNRESOLVED' | 'RESOLVED'
  resolvedAt: string | null
  resolvedBy: number | null
  createdAt: string
  updatedAt: string
}

export interface AttendanceView {
  appointmentId: number
  userId: number
  markedBy: number
  createdAt: string
}

export const MUTUAL_AID_ENDPOINTS = {
  post: (postId: number) => `/mutual-aid/posts/${postId}`,
  batch: '/mutual-aid/posts/statuses',
  lostFoundStatus: (postId: number) => `/mutual-aid/posts/${postId}/status`,
  helpRequest: (postId: number) => `/help-requests/${postId}`,
  helpRequestStatus: (postId: number) => `/help-requests/${postId}/status`,
  attendance: (appointmentId: number) => `/appointments/${appointmentId}/attendance`,
} as const

function requirePositive(id: number, label: string): number {
  if (!Number.isInteger(id) || id <= 0) {
    throw new Error(`${label}必须是正整数，收到：${String(id)}`)
  }
  return id
}

/** 单个动态的互助聚合状态；不可见动态返回 404。 */
export function getMutualAidStatus(postId: number): Promise<MutualAidStatusView> {
  return get<MutualAidStatusView>(MUTUAL_AID_ENDPOINTS.post(requirePositive(postId, '动态 ID ')))
}

/** 列表页批量状态；最多 100 条，不可见项由服务端省略。 */
export function getMutualAidStatuses(postIds: number[]): Promise<{ items: MutualAidStatusView[] }> {
  const ids = postIds.filter((id) => Number.isInteger(id) && id > 0).slice(0, 100)
  if (ids.length === 0) {
    return Promise.resolve({ items: [] })
  }
  return post<{ items: MutualAidStatusView[] }>(MUTUAL_AID_ENDPOINTS.batch, { postIds: ids })
}

/** 求助：仅作者可把未解决改为已解决；再次调用返回 409。 */
export function resolveHelpRequest(postId: number): Promise<HelpRequestView> {
  return patch<HelpRequestView>(MUTUAL_AID_ENDPOINTS.helpRequestStatus(requirePositive(postId, '动态 ID ')), {
    action: 'RESOLVE',
  })
}

/** 失物：作者标记已找到或关闭；终态后再次操作返回 409。 */
export function setLostFoundStatus(postId: number, action: LostFoundAction): Promise<MutualAidStatusView> {
  return patch<MutualAidStatusView>(MUTUAL_AID_ENDPOINTS.lostFoundStatus(requirePositive(postId, '动态 ID ')), {
    action,
  })
}

/** 缺人：作者标记某位已通过报名者已到位；重复标记幂等。 */
export function markAttendance(appointmentId: number, userId: number): Promise<AttendanceView> {
  return post<AttendanceView>(MUTUAL_AID_ENDPOINTS.attendance(requirePositive(appointmentId, '预约 ID ')), {
    userId: requirePositive(userId, '用户 ID '),
  })
}

/** 作者/管理员分页查看到位记录（M07 新增）。 */
export function listAttendance(appointmentId: number, query: PageQuery = {}): Promise<PageResult<AttendanceView>> {
  return get<PageResult<AttendanceView>>(MUTUAL_AID_ENDPOINTS.attendance(requirePositive(appointmentId, '预约 ID ')), {
    page: query.page,
    pageSize: query.pageSize,
  })
}
