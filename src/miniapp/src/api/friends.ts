/**
 * 好友接口 · 维护人：M05（第二周）
 *
 * 契约见 specs/contracts/m01-social-statistics.md「好友接口」：
 *   GET    /users/search?keyword&page&pageSize        搜索用户（不含本人/管理员/禁用）
 *   POST   /friend-requests {userId}                   发送申请
 *   GET    /friend-requests?direction&page&pageSize    待处理申请（默认 incoming）
 *   PUT    /friend-requests/{id} {action}              接收人接受/拒绝
 *   GET    /friends?page&pageSize                      好友列表
 *   DELETE /friends/{userId}                           解除好友（重复解除也算成功）
 *
 * 所有接口都用统一请求层：自动带令牌、401 清理登录态、错误统一为 ApiError。
 * 仅 ACTIVE 普通用户可用；管理员调用返回 403（页面按错误提示处理，不自行绕过）。
 */

import { del, get, post, put } from './http.ts'
import { authStore } from '../stores/auth.ts'
import type { PageQuery, PageResult } from './types.ts'

/** 与服务端 relationship 字段一致。 */
export type FriendRelationship = 'NONE' | 'PENDING_SENT' | 'PENDING_RECEIVED' | 'FRIEND'

export type FriendRequestDirection = 'incoming' | 'outgoing'
export type FriendRequestAction = 'ACCEPT' | 'REJECT'
export type FriendRequestStatus = 'PENDING' | 'ACCEPTED' | 'REJECTED' | 'CANCELLED'

/** 申请人/接收人/好友的公共资料（role 固定 USER）。 */
export interface FriendUser {
  id: number
  account: string
  nickname: string
  role?: 'USER' | 'ADMIN'
}

/** 搜索结果项：relationship 为 NONE 时可发送申请，待处理项才带 requestId。 */
export interface SearchUserItem extends FriendUser {
  relationship: FriendRelationship
  requestId: number | null
}

/** 好友申请。 */
export interface FriendRequestView {
  id: number
  requester: FriendUser
  recipient: FriendUser
  status: FriendRequestStatus
  createdAt: string
  handledAt: string | null
}

export const FRIEND_ENDPOINTS = {
  search: '/users/search',
  requests: '/friend-requests',
  request: (requestId: number) => `/friend-requests/${requestId}`,
  friends: '/friends',
  friend: (userId: number) => `/friends/${userId}`,
} as const

/** 用户 ID 必须是正整数，避免拼出 /friends/undefined 这类请求。 */
export function requireUserId(userId: number): number {
  if (!Number.isInteger(userId) || userId <= 0) {
    throw new Error(`用户 ID 必须是正整数，收到：${String(userId)}`)
  }
  return userId
}

/** 搜索用户：keyword 去首尾空白后 1–64 字符，空串直接报错，不发无意义请求。 */
export function searchUsers(keyword: string, query: PageQuery = {}): Promise<PageResult<SearchUserItem>> {
  const trimmed = keyword.trim()
  if (trimmed.length === 0) {
    throw new Error('搜索关键词不能为空')
  }
  if (trimmed.length > 64) {
    throw new Error('搜索关键词最多 64 个字符')
  }
  return get<PageResult<SearchUserItem>>(FRIEND_ENDPOINTS.search, {
    keyword: trimmed,
    page: query.page,
    pageSize: query.pageSize,
  })
}

/** 发送好友申请：已有好友或任一方向待处理时服务端返回 409。 */
export function sendFriendRequest(userId: number): Promise<FriendRequestView> {
  return post<FriendRequestView>(FRIEND_ENDPOINTS.requests, { userId: requireUserId(userId) })
}

/** 待处理申请列表（最新 ID 在前）；默认收到的申请。 */
export function listFriendRequests(
  direction: FriendRequestDirection = 'incoming',
  query: PageQuery = {}
): Promise<PageResult<FriendRequestView>> {
  return get<PageResult<FriendRequestView>>(FRIEND_ENDPOINTS.requests, {
    direction,
    page: query.page,
    pageSize: query.pageSize,
  })
}

/** 接收人处理申请；已处理/已取消再次处理返回 409。 */
export function handleFriendRequest(
  requestId: number,
  action: FriendRequestAction
): Promise<FriendRequestView> {
  return put<FriendRequestView>(FRIEND_ENDPOINTS.request(requireUserId(requestId)), { action })
}

/** 好友列表（ID 倒序，已过滤禁用用户）。 */
export function listFriends(query: PageQuery = {}): Promise<PageResult<FriendUser>> {
  return get<PageResult<FriendUser>>(FRIEND_ENDPOINTS.friends, {
    page: query.page,
    pageSize: query.pageSize,
  })
}

/** 解除好友：重复解除按成功处理；目标已禁用仍可解除。 */
export function removeFriend(userId: number): Promise<null> {
  return del<null>(FRIEND_ENDPOINTS.friend(requireUserId(userId)))
}

/** 作者主页需要展示的、当前登录用户与作者的关系。 */
export type AuthorRelationship = FriendRelationship | 'SELF'

export interface AuthorRelationshipView {
  relationship: AuthorRelationship
  /** 仅 PENDING_RECEIVED 时存在，用于接受/拒绝。 */
  requestId: number | null
}

/**
 * 读取“我与作者”的权威关系（M01 `GET /users/{id}/relationship`）。
 *
 * 游客不调用关系接口（它要求登录），页面先展示公开主页；本人直接返回 SELF。
 * `requestId` 仅 PENDING_RECEIVED 时返回，用于接受/拒绝。
 */
export async function getAuthorRelationship(userId: number): Promise<AuthorRelationshipView> {
  const id = requireUserId(userId)
  if (authStore.isLoggedIn && authStore.user?.id === id) {
    return { relationship: 'SELF', requestId: null }
  }
  if (!authStore.isLoggedIn) {
    return { relationship: 'NONE', requestId: null }
  }

  const result = await get<{ userId?: number; relationship: AuthorRelationship; requestId?: number | null }>(
    `/users/${id}/relationship`,
  )
  return {
    relationship: result.relationship,
    requestId: result.requestId ?? null,
  }
}
