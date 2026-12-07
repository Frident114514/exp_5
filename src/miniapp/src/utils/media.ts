import type { MediaItem, MediaProcessingStatus, MediaType } from '../api/types.ts'

export const MAX_IMAGES = 9
export const MAX_VIDEO_COUNT = 1
export const MAX_IMAGE_BYTES = 10 * 1024 * 1024
export const MAX_VIDEO_BYTES = 50 * 1024 * 1024
export const MAX_VIDEO_DURATION_SECONDS = 60

export type MediaUploadState = 'uploading' | 'success' | 'error'

export interface EditableMediaItem {
  localId: string
  source: 'local' | 'existing'
  type: MediaType
  filePath: string
  name: string
  mimeType: string
  size: number
  uploadStatus: MediaUploadState
  progress: number
  mediaId?: number
  url?: string
  error?: string
  processingStatus?: MediaProcessingStatus
  processingMessage?: string
}

export interface SelectedLocalFile {
  path: string
  name?: string
  size?: number
  mimeType?: string
}

export function createLocalId(): string {
  return `media-${Date.now()}-${Math.random().toString(36).slice(2, 9)}`
}

export function fileExtension(name: string): string {
  const clean = name.split('?')[0]
  const index = clean.lastIndexOf('.')
  return index >= 0 ? clean.slice(index + 1).toLowerCase() : ''
}

export function inferMediaType(name: string, mimeType = ''): MediaType | null {
  const lowerMime = mimeType.toLowerCase()
  if (lowerMime.startsWith('image/')) return 'IMAGE'
  if (lowerMime.startsWith('video/')) return 'VIDEO'
  const extension = fileExtension(name)
  if (['jpg', 'jpeg', 'png', 'webp'].includes(extension)) return 'IMAGE'
  if (extension === 'mp4') return 'VIDEO'
  return null
}

export function validateSelectedFile(file: SelectedLocalFile, type: MediaType): string {
  const name = file.name || file.path
  const extension = fileExtension(name)
  const mime = (file.mimeType || '').toLowerCase()
  const size = Number(file.size || 0)

  if (type === 'IMAGE') {
    const validExtension = ['jpg', 'jpeg', 'png', 'webp'].includes(extension)
    const validMime = !mime || ['image/jpeg', 'image/png', 'image/webp'].includes(mime)
    if (!validExtension || !validMime) return '图片仅支持 JPEG、PNG 或 WebP'
    if (size > MAX_IMAGE_BYTES) return '单张图片不能超过 10 MB'
    return ''
  }

  if (extension !== 'mp4' || (mime && mime !== 'video/mp4')) {
    return '视频仅支持 MP4'
  }
  if (size > MAX_VIDEO_BYTES) return '视频不能超过 50 MB'
  return ''
}

export function validateMediaComposition(items: EditableMediaItem[]): string {
  const images = items.filter((item) => item.type === 'IMAGE').length
  const videos = items.filter((item) => item.type === 'VIDEO').length
  if (images > 0 && videos > 0) return '图片和视频不能混合发布'
  if (videos > MAX_VIDEO_COUNT) return '一条动态只能包含 1 个视频'
  if (images > MAX_IMAGES) return `最多选择 ${MAX_IMAGES} 张图片`
  if (items.some((item) => item.uploadStatus === 'uploading')) return '请等待媒体上传完成'
  if (items.some((item) => item.uploadStatus === 'error')) return '有媒体上传失败，请重试或移除'
  return ''
}

export function mediaIdsFrom(items: EditableMediaItem[]): number[] {
  return items
    .map((item) => item.mediaId)
    .filter((id): id is number => Number.isInteger(id) && Number(id) > 0)
}

export function canAddImages(items: EditableMediaItem[]): boolean {
  return !items.some((item) => item.type === 'VIDEO') && items.filter((item) => item.type === 'IMAGE').length < MAX_IMAGES
}

export function canAddVideo(items: EditableMediaItem[]): boolean {
  return items.length === 0
}

export function resolveProcessingStatus(media: MediaItem): MediaProcessingStatus {
  if (media.processingStatus) return media.processingStatus
  if (media.status === 'PROCESSING' || media.status === 'PENDING') return 'PROCESSING'
  if (media.status === 'FAILED' || media.status === 'DELETED') return 'FAILED'
  return 'READY'
}

export function toEditableMediaItem(media: MediaItem): EditableMediaItem {
  return {
    localId: `existing-${media.id}`,
    source: 'existing',
    type: media.type,
    filePath: media.url,
    name: media.type === 'VIDEO' ? `视频 ${media.id}` : `图片 ${media.id}`,
    mimeType: media.type === 'VIDEO' ? 'video/mp4' : '',
    size: 0,
    uploadStatus: 'success',
    progress: 100,
    mediaId: media.id,
    url: media.url,
    processingStatus: resolveProcessingStatus(media),
    processingMessage: media.processingMessage,
  }
}

export function processingStatusText(status: MediaProcessingStatus): string {
  if (status === 'PROCESSING') return '处理中'
  if (status === 'FAILED') return '处理失败'
  return '可播放'
}