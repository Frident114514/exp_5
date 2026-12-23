/**
 * 媒体上传 · 维护人：M05（第 4 周接入 M03 契约 specs/contracts/media-module.md）
 *
 * POST /media，multipart/form-data，字段名 file。
 * 动态图片 JPEG/PNG/WebP ≤ 30MB；视频 MP4/MOV ≤ 50MB。上传后状态 PENDING，发布动态时用 mediaId 绑定。
 */
import { apiErrorFromResponse, createApiError, get, notifyUnauthorized, post } from './http.ts'
import { buildApiUrl } from '../config/env.ts'
import { authStore } from '../stores/auth.ts'
import { recordUploadRate } from '../utils/choosePostMedia.ts'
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

function isRetryableUploadFailure(message: string): boolean {
  if (/domain|合法域名|file not found|no such file|file error|文件不存在|ENOENT|abort|cancel|取消|证书|certificate/i.test(message)) return false
  return /network|timeout|timed out|connection|socket|ECONN|超时|连接中断|网络|503|502|504|408/i.test(message)
}

function isRetryableStatus(status: number): boolean {
  return status === 0 || [408, 502, 503, 504].includes(status)
}

function isTemporaryError(error: unknown): boolean {
  return isRetryableStatus((error as { status?: number })?.status ?? -1)
}

const UPLOAD_TIMEOUT_MS = 300_000
const PART_BYTES = 1024 * 1024

export async function uploadMedia(
  filePath: string,
  onProgress?: (percent: number) => void,
  fileName?: string,
): Promise<MediaUploadResult> {
  const started = Date.now()
  // #ifdef H5
  if (filePath.startsWith('blob:')) {
    const file = await fetch(filePath).then((response) => response.blob()).catch(() => {
      throw createApiError(0, 'NETWORK_ERROR', '无法读取所选文件，请重新选择')
    })
    if (file.size > PART_BYTES) {
      const result = await uploadInParts(file, fileName, onProgress)
      recordUploadRate(file.size, Date.now() - started)
      return result
    }
  }
  // #endif

  return uploadSingle(filePath, onProgress, started, 0, authStore.token)
}

function uploadSingle(filePath: string, onProgress: ((percent: number) => void) | undefined, started: number, retry: number, token: string): Promise<MediaUploadResult> {
  return new Promise<MediaUploadResult>((resolve, reject) => {
    function retryLater(error: unknown): void {
      setTimeout(() => {
        if (token !== authStore.token) return reject(error)
        void uploadSingle(filePath, onProgress, started, retry + 1, token).then(resolve, reject)
      }, 500 * (retry + 1))
    }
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
          if (envelope.data.size) recordUploadRate(envelope.data.size, Date.now() - started)
          resolve(envelope.data)
          return
        }
        const error = apiErrorFromResponse(res.statusCode, body)
        if (res.statusCode === 401 || error.code === 'UNAUTHENTICATED') {
          notifyUnauthorized('/media', token ?? '')
        }
        if (retry < 2 && isRetryableStatus(res.statusCode)) return retryLater(error)
        reject(error)
      },
      fail: (err) => {
        const message = err.errMsg ?? ''
        const error = createApiError(0, 'NETWORK_ERROR', uploadFailure(message))
        if (retry < 2 && isRetryableUploadFailure(message)) return retryLater(error)
        reject(error)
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
  if (maxPartBytes < PART_BYTES) throw createApiError(413, 'UNKNOWN_ERROR', '服务端分片上限不足，请稍后重试')
  // Spring parses a multipart form before taking the session lock. Raw PUT holds it during network I/O.
  const parallel = file.type.startsWith('video/') || /\.(mp4|mov)$/i.test(fileName || '') ? 2 : 1
  const sent = new Array<number>(totalParts).fill(0)
  async function uploadIndexes(indexes: number[]): Promise<unknown> {
    let cursor = 0
    let failure: unknown
    async function worker(): Promise<void> {
      while (!failure && cursor < indexes.length) {
        const index = indexes[cursor++]! - 1
        const part = file.slice(index * PART_BYTES, (index + 1) * PART_BYTES)
        const report = (bytes: number) => {
          sent[index] = Math.max(sent[index], Math.min(part.size, bytes))
          const total = sent.reduce((sum, n) => sum + n, 0)
          if (total) onProgress?.(Math.min(99, Math.max(1, Math.floor(total / file.size * 100))))
        }
        for (let attempt = 0; attempt < 3 && !failure; attempt++) {
          try {
            await uploadPartWithProgress(`${path}/parts/${index + 1}`, part, report)
            report(part.size)
            break
          } catch (error) {
            if (attempt === 2 || !isTemporaryError(error)) {
              failure ??= error
              return
            }
            await new Promise(resolve => setTimeout(resolve, 500 * 2 ** attempt))
          }
        }
      }
    }
    await Promise.all(Array.from({ length: Math.min(parallel, indexes.length) }, worker))
    return failure
  }
  async function resume(): Promise<void> {
    // A timed-out response may still have reached the server. Query session state and send only missing parts.
    let state: { missingParts: number[] }
    try {
      state = await get(path)
    } catch (error) {
      if (!isTemporaryError(error)) throw error
      await new Promise(resolve => setTimeout(resolve, 500))
      state = await get(path)
    }
    const failure = await uploadIndexes(state.missingParts)
    if (failure) throw failure
  }

  const failure = await uploadIndexes(Array.from({ length: totalParts }, (_, index) => index + 1))
  if (failure) {
    if (!isTemporaryError(failure)) throw failure
    await resume()
  }

  const complete = () => post<MediaUploadResult>(`${path}/complete`, undefined, { timeout: UPLOAD_TIMEOUT_MS })
  try {
    return await complete()
  } catch (error) {
    const cause = error as { status?: number; message?: string }
    const missing = cause.status === 400 && cause.message?.includes('尚未上传完成的分片')
    if (!missing && !isTemporaryError(error)) throw error
    try {
      await resume()
    } catch (recoveryError) {
      // 合并成功但响应丢失时，服务端已移除会话。不能将它误报为“媒体不存在”。
      if ((recoveryError as { status?: number }).status === 404) throw error
      throw recoveryError
    }
    return complete()
  }
}

function uploadPartWithProgress(
  path: string,
  part: Blob,
  onProgress: (uploadedBytes: number) => void,
): Promise<void> {
  return new Promise<void>((resolve, reject) => {
    const token = authStore.token
    const xhr = new XMLHttpRequest()
    xhr.open('POST', buildApiUrl(path))
    xhr.timeout = 90_000
    if (token) xhr.setRequestHeader('Authorization', `Bearer ${token}`)
    xhr.upload.onprogress = (event) => {
      if (event.lengthComputable && event.total > 0) {
        onProgress(Math.floor(part.size * event.loaded / event.total))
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
    const form = new FormData()
    form.append('file', part, 'part.bin')
    xhr.send(form)
  })
}
// #endif
