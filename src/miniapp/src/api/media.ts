/**
 * 媒体上传 · 维护人：M05（第 4 周接入 M03 契约 specs/contracts/media-module.md）
 *
 * POST /media，multipart/form-data，字段名 file。
 * 动态图片 JPEG/PNG/WebP ≤ 30MB；视频 MP4 ≤ 50MB。上传后状态 PENDING，发布动态时用 mediaId 绑定。
 */
import { apiErrorFromResponse, createApiError, fallbackMessage, notifyUnauthorized } from './http.ts'
import { buildApiUrl } from '../config/env.ts'
import { authStore } from '../stores/auth.ts'
import type { MediaUploadResult } from './types.ts'

function parseBody(raw: unknown): unknown {
  if (typeof raw === 'string') {
    try {
      return JSON.parse(raw)
    } catch {
      return null
    }
  }
  return raw
}

export function uploadMedia(
  filePath: string,
  onProgress?: (percent: number) => void,
): Promise<MediaUploadResult> {
  return new Promise<MediaUploadResult>((resolve, reject) => {
    const token = authStore.token
    const task = uni.uploadFile({
      url: buildApiUrl('/media'),
      filePath,
      name: 'file',
      header: token ? { Authorization: `Bearer ${token}` } : {},
      success: (res) => {
        const body = parseBody(res.data)
        const envelope = body as { code?: string; data?: MediaUploadResult } | null
        if (res.statusCode >= 200 && res.statusCode < 300 && envelope && envelope.code === 'OK' && envelope.data) {
          resolve(envelope.data)
          return
        }
        const error = apiErrorFromResponse(res.statusCode, body)
        if (res.statusCode === 401 || error.code === 'UNAUTHENTICATED') {
          notifyUnauthorized('/media', token ?? '')
        }
        reject(error)
      },
      fail: () => {
        reject(createApiError(0, 'NETWORK_ERROR', fallbackMessage(0)))
      },
    })
    if (onProgress && typeof task.onProgressUpdate === 'function') {
      task.onProgressUpdate((event) => {
        onProgress(Math.max(0, Math.min(100, Math.round(event.progress))))
      })
    }
  })
}
