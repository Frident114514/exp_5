/**
 * 媒体上传 · 维护人：M05（第 4 周接入 M03 契约 specs/contracts/media-module.md）
 *
 * POST /media，multipart/form-data，字段名 file。
 * 动态图片 JPEG/PNG/WebP ≤ 30MB；视频 MP4/MOV ≤ 50MB。上传后状态 PENDING，发布动态时用 mediaId 绑定。
 */
import { apiErrorFromResponse, createApiError, del, notifyUnauthorized, post } from './http.ts'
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

const UPLOAD_TIMEOUT_MS = 300_000
// The backend accepts 10 MiB parts. 8 MiB reduces serial request round trips while leaving headroom.
const PART_BYTES = 8 * 1024 * 1024

export async function uploadMedia(
  filePath: string,
  onProgress?: (percent: number) => void,
  fileName?: string,
): Promise<MediaUploadResult> {
  // #ifdef H5
  if (filePath.startsWith('blob:')) {
    const file = await fetch(filePath).then((response) => response.blob()).catch(() => {
      throw createApiError(0, 'NETWORK_ERROR', '无法读取所选文件，请重新选择')
    })
    if (file.size > PART_BYTES) return uploadInParts(file, fileName, onProgress)
  }
  // #endif

  return new Promise<MediaUploadResult>((resolve, reject) => {
    const token = authStore.token
    const task = uni.uploadFile({
      url: buildApiUrl('/media'),
      filePath,
      name: 'file',
      timeout: UPLOAD_TIMEOUT_MS,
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

// #ifdef H5
async function uploadInParts(
  file: Blob,
  fileName?: string,
  onProgress?: (percent: number) => void,
): Promise<MediaUploadResult> {
  const totalParts = Math.ceil(file.size / PART_BYTES)
  const { uploadId, maxPartBytes } = await post<{ uploadId: string; maxPartBytes: number }>(
    '/media/multipart/init',
    { fileName: fileName || 'upload', mimeType: file.type, totalSize: file.size, totalParts },
  )
  const path = `/media/multipart/${encodeURIComponent(uploadId)}`
  try {
    if (maxPartBytes < PART_BYTES) throw createApiError(413, 'UNKNOWN_ERROR', '服务端分片上限不足，请稍后重试')
    let highestProgress = 0
    const reportProgress = (uploadedBytes: number): void => {
      const percent = uploadedBytes > 0 ? Math.max(1, Math.floor(uploadedBytes / file.size * 100)) : 0
      highestProgress = Math.max(highestProgress, Math.min(99, percent))
      onProgress?.(highestProgress)
    }
    for (let index = 0; index < totalParts; index += 1) {
      const end = Math.min(file.size, (index + 1) * PART_BYTES)
      const part = file.slice(index * PART_BYTES, end)
      const uploadedBeforePart = index * PART_BYTES
      const partPath = `${path}/parts/${index + 1}`
      try {
        await uploadPartWithProgress(partPath, part, uploadedBeforePart, file.size, reportProgress)
      } catch (error) {
        // A part can be overwritten at the same index if its response was lost.
        if ((error as { status?: number })?.status !== 0) throw error
        await uploadPartWithProgress(partPath, part, uploadedBeforePart, file.size, reportProgress)
      }
      reportProgress(end)
    }
    return await post<MediaUploadResult>(`${path}/complete`, undefined, { timeout: UPLOAD_TIMEOUT_MS })
  } catch (error) {
    void del(path).catch(() => {})
    throw error
  }
}

function uploadPartWithProgress(
  path: string,
  part: Blob,
  uploadedBeforePart: number,
  fileSize: number,
  onProgress: (uploadedBytes: number) => void,
): Promise<void> {
  return new Promise<void>((resolve, reject) => {
    const token = authStore.token
    const xhr = new XMLHttpRequest()
    xhr.open('PUT', buildApiUrl(path))
    xhr.timeout = UPLOAD_TIMEOUT_MS
    xhr.setRequestHeader('Content-Type', 'application/octet-stream')
    if (token) xhr.setRequestHeader('Authorization', `Bearer ${token}`)
    xhr.upload.onprogress = (event) => {
      if (event.lengthComputable && fileSize > 0) {
        onProgress(Math.min(fileSize, uploadedBeforePart + event.loaded))
      }
    }
    xhr.onload = () => {
      const body = parseBody(xhr.responseText)
      const envelope = body as { code?: string } | null
      if (xhr.status >= 200 && xhr.status < 300 && envelope?.code === 'OK') {
        resolve()
        return
      }
      const error = apiErrorFromResponse(xhr.status, body)
      if (xhr.status === 401 || error.code === 'UNAUTHENTICATED') {
        notifyUnauthorized(path, token ?? '')
      }
      reject(error)
    }
    xhr.onerror = () => reject(createApiError(0, 'NETWORK_ERROR', '上传连接中断，请稍后重试'))
    xhr.ontimeout = () => reject(createApiError(0, 'NETWORK_ERROR', '上传分片超时，请检查网络后重试'))
    xhr.onabort = () => reject(createApiError(0, 'NETWORK_ERROR', '上传已中断，请稍后重试'))
    xhr.send(part)
  })
}
// #endif
