import {
  API_ERROR_CODES,
  PostApiError,
  type ApiEnvelope,
  type ApiErrorCode,
  type MediaType,
  type MediaUploadResult,
} from './types'

export interface UploadProgressEvent {
  progress: number
}

export interface MediaUploadTask {
  abort?: () => void
  onProgressUpdate?: (listener: (event: UploadProgressEvent) => void) => void
}

export interface MediaUploadResponse {
  statusCode: number
  data: string | unknown
}

export interface MediaUploadTransportOptions {
  url: string
  filePath: string
  header: Record<string, string>
  onProgress: (progress: number) => void
  onSuccess: (response: MediaUploadResponse) => void
  onFailure: (error: { errMsg?: string }) => void
}

export interface MediaUploadTransport {
  upload(options: MediaUploadTransportOptions): MediaUploadTask
}

export interface UploadMediaOptions {
  filePath: string
  type: MediaType
  onProgress?: (progress: number) => void
  onTask?: (task: MediaUploadTask) => void
}

export interface MediaUploader {
  upload(options: UploadMediaOptions): Promise<MediaUploadResult>
}

export interface MediaUploaderDependencies {
  getUrl: () => string
  getToken: () => string
  onUnauthorized?: () => void
}

const KNOWN_ERROR_CODES = new Set<string>(Object.values(API_ERROR_CODES))

function normalizeCode(code: unknown, status: number): ApiErrorCode {
  if (typeof code === 'string' && KNOWN_ERROR_CODES.has(code)) return code as ApiErrorCode
  if (status === 400) return 'VALIDATION_ERROR'
  if (status === 401) return 'UNAUTHENTICATED'
  if (status === 403) return 'FORBIDDEN'
  if (status === 404) return 'NOT_FOUND'
  if (status === 413) return 'FILE_TOO_LARGE'
  if (status === 415) return 'UNSUPPORTED_MEDIA_TYPE'
  return 'DEPENDENCY_UNAVAILABLE'
}

function parseBody(data: string | unknown): ApiEnvelope<MediaUploadResult> | null {
  if (typeof data === 'string') {
    try {
      return JSON.parse(data) as ApiEnvelope<MediaUploadResult>
    } catch {
      return null
    }
  }
  return data && typeof data === 'object' ? (data as ApiEnvelope<MediaUploadResult>) : null
}

export function parseMediaUploadResponse(
  response: MediaUploadResponse,
  onUnauthorized?: () => void,
): MediaUploadResult {
  const body = parseBody(response.data)
  if (response.statusCode >= 200 && response.statusCode < 300 && body?.code === 'OK' && body.data) {
    return body.data
  }
  if (response.statusCode === 401) onUnauthorized?.()
  throw new PostApiError(
    normalizeCode(body?.code, response.statusCode),
    body?.message || (response.statusCode >= 500 ? '服务端暂时不可用' : '媒体上传失败'),
  )
}

export function createMediaUploaderCore(
  transport: MediaUploadTransport,
  dependencies: MediaUploaderDependencies,
): MediaUploader {
  return {
    upload(options) {
      const token = dependencies.getToken()
      if (!token) return Promise.reject(new PostApiError('UNAUTHENTICATED', '请先登录后再上传媒体'))

      return new Promise<MediaUploadResult>((resolve, reject) => {
        try {
          const task = transport.upload({
            url: dependencies.getUrl(),
            filePath: options.filePath,
            header: { Authorization: `Bearer ${token}` },
            onProgress(progress) {
              options.onProgress?.(Math.max(0, Math.min(100, Math.round(progress))))
            },
            onSuccess(response) {
              try {
                resolve(parseMediaUploadResponse(response, dependencies.onUnauthorized))
              } catch (error) {
                reject(error)
              }
            },
            onFailure(error) {
              const cancelled = String(error.errMsg || '').toLowerCase().includes('abort')
              reject(new PostApiError(cancelled ? 'CANCELLED' : 'NETWORK_ERROR', cancelled ? '已取消上传' : '媒体上传失败，请检查网络后重试'))
            },
          })
          if (task) options.onTask?.(task)
        } catch (error) {
          reject(error instanceof Error ? error : new PostApiError('NETWORK_ERROR', '媒体上传失败'))
        }
      })
    },
  }
}