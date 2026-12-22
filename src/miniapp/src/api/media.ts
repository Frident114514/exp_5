/**
 * 媒体上传 · 维护人：M05（第 4 周接入 M03 契约 specs/contracts/media-module.md）
 *
 * POST /media，multipart/form-data，字段名 file。
 * 动态图片 JPEG/PNG/WebP ≤ 30MB；视频 MP4/MOV ≤ 50MB。上传后状态 PENDING，发布动态时用 mediaId 绑定。
 */
import { apiErrorFromResponse, createApiError, notifyUnauthorized } from './http.ts'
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

function uploadFailure(message: string): string {
  if (/url not in domain list|domain.*(?:not allowed|not configured)|合法域名/i.test(message)) {
    return '微信未授权此上传域名，请联系管理员配置'
  }
  if (/timeout|timed out|超时/i.test(message)) {
    return '等待上传响应超时，请稍后重试'
  }
  if (/ssl|certificate|tls|证书/i.test(message)) {
    return '上传地址的 HTTPS 连接失败，请稍后重试'
  }
  if (/file not found|no such file|file error|文件不存在/i.test(message)) {
    return '无法读取所选文件，请重新选择'
  }
  return '上传连接中断，请稍后重试'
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
      fail: (err) => {
        reject(createApiError(0, 'NETWORK_ERROR', uploadFailure(err.errMsg ?? '')))
      },
    })
    if (onProgress && typeof task.onProgressUpdate === 'function') {
      task.onProgressUpdate((event) => {
        onProgress(Math.max(0, Math.min(99, Math.round(event.progress))))
      })
    }
  })
}
