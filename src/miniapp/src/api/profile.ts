/**
 * 本人资料与作者公开资料 · 维护人：M05（第 4 周接入 M01 契约 specs/contracts/m01-profile.md）
 *
 *   PATCH /users/me/profile        修改昵称（允许重名，1–32 码点）
 *   POST  /users/me/avatar         上传已由前端裁剪好的正方形头像（multipart 字段 file）
 *   GET   /users/{id}/profile      作者公开资料（id/nickname/avatarUrl）
 *   GET   /users/{id}/posts        作者公开动态（参数同广场）
 */
import {
  apiErrorFromResponse,
  createApiError,
  fallbackMessage,
  get,
  notifyUnauthorized,
  patch,
} from './http.ts'
import { buildApiUrl } from '../config/env.ts'
import { authStore } from '../stores/auth.ts'
import type { AuthUser, PageResult, PostSummary, PublicProfile } from './types.ts'
import type { PostListQuery } from './posts.ts'
import { normalizePageQuery } from './posts.ts'

export function updateNickname(nickname: string): Promise<AuthUser> {
  return patch<AuthUser>('/users/me/profile', { nickname })
}

export function getPublicProfile(userId: number): Promise<PublicProfile> {
  return get<PublicProfile>(`/users/${userId}/profile`)
}

/** 作者公开动态；作者不存在或被禁用时后端返回空页。 */
export function getAuthorPosts(userId: number, query: PostListQuery = {}): Promise<PageResult<PostSummary>> {
  const { page, pageSize } = normalizePageQuery(query)
  return get<PageResult<PostSummary>>(`/users/${userId}/posts`, {
    page,
    pageSize,
    from: query.from,
    to: query.to,
    tag: query.tag,
    sort: query.sort,
    kind: query.kind,
    businessStatus: query.businessStatus,
  })
}

interface UploadContext {
  url: string
  filePath: string
  header: Record<string, string>
  name: string
}

function parseUploadBody(raw: unknown): unknown {
  if (typeof raw === 'string') {
    try {
      return JSON.parse(raw)
    } catch {
      return null
    }
  }
  return raw
}

/**
 * 上传头像（filePath 为前端裁剪后的 JPEG/PNG 临时文件）。
 * 成功返回最新本人资料，页面需要同步到 authStore。
 */
export function uploadAvatar(filePath: string): Promise<AuthUser> {
  return new Promise<AuthUser>((resolve, reject) => {
    const token = authStore.token
    const context: UploadContext = {
      url: buildApiUrl('/users/me/avatar'),
      filePath,
      name: 'file',
      header: token ? { Authorization: `Bearer ${token}` } : {},
    }
    uni.uploadFile({
      url: context.url,
      filePath: context.filePath,
      name: context.name,
      header: context.header,
      success: (res) => {
        const body = parseUploadBody(res.data)
        const envelope = body as { code?: string; data?: AuthUser } | null
        if (res.statusCode >= 200 && res.statusCode < 300 && envelope && envelope.code === 'OK' && envelope.data) {
          resolve(envelope.data)
          return
        }
        const error = apiErrorFromResponse(res.statusCode, body)
        if (res.statusCode === 401 || error.code === 'UNAUTHENTICATED') {
          notifyUnauthorized('/users/me/avatar', token ?? '')
        }
        reject(error)
      },
      fail: () => {
        reject(createApiError(0, 'NETWORK_ERROR', fallbackMessage(0)))
      },
    })
  })
}
