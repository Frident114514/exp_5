/**
 * 选择媒体时的格式判断。
 *
 * 注意：临时路径不一定带扩展名。
 * - H5 的 uni.chooseImage 返回 blob: 地址，路径本身没有 .jpg；
 * - 微信部分场景返回的临时路径也可能没有扩展名。
 * 因此优先使用文件 MIME 或原始文件名，无法判断时交由后端按文件实际内容校验，
 * 不能因为「路径没有扩展名」或「扩展名丢失」就误报格式不支持。
 */
export type ChosenMediaKind = 'image' | 'video'

export interface ChosenMediaInfo {
  path: string
  kind: ChosenMediaKind
  size: number
  name?: string
  mime?: string
}

export const POST_IMAGE_MAX_MB = 30
export const IMAGE_EXTS = ['jpg', 'jpeg', 'png', 'webp'] as const
export const VIDEO_EXTS = ['mp4', 'mov'] as const

const MIME_EXTS: Record<string, string> = {
  'image/jpeg': 'jpg',
  'image/jpg': 'jpg',
  'image/pjpeg': 'jpg',
  'image/png': 'png',
  'image/webp': 'webp',
  'video/mp4': 'mp4',
  'video/quicktime': 'mov',
}

function extFromMime(mime: string | undefined): string | null {
  const base = (mime ?? '').split(';')[0].trim().toLowerCase()
  if (!base) return null
  if (MIME_EXTS[base]) return MIME_EXTS[base]
  // 未知但明确是 image/ 或 video/ 的 MIME，用子类型参与校验（如 image/heic -> heic）。
  if (base.startsWith('image/') || base.startsWith('video/')) {
    return base.slice(base.indexOf('/') + 1)
  }
  return null
}

function extFromCandidate(candidate: string | undefined): string | null {
  if (!candidate) return null

  // 画布导出、H5 处理后的 data URL 没有扩展名，类型写在 data:image/jpeg;base64, 里。
  const dataMatch = /^data:(image|video)\/([a-z0-9.+-]+)/i.exec(candidate)
  if (dataMatch) {
    const family = dataMatch[1].toLowerCase()
    const subtype = dataMatch[2].toLowerCase()
    return MIME_EXTS[`${family}/${subtype}`] ?? subtype
  }

  const clean = candidate.split(/[?#]/)[0]
  const match = /\.([A-Za-z0-9]+)$/.exec(clean)
  return match ? match[1].toLowerCase() : null
}

/** 返回识别出的媒体扩展名（jpg/png/webp/mp4 等）；无法判断时返回 null。 */
export function mediaExtOf(
  info: Pick<ChosenMediaInfo, 'path' | 'name' | 'mime'>,
): string | null {
  return extFromMime(info.mime) ?? extFromCandidate(info.name) ?? extFromCandidate(info.path)
}

/**
 * 仅在能从 MIME / 原始文件名 / 路径识别出明确不支持的类型时返回错误文案。
 * 返回 null 表示无法确认格式：允许进入上传，由后端按真实内容校验并返回具体错误。
 */
export function chosenMediaFormatError(
  info: Pick<ChosenMediaInfo, 'path' | 'kind' | 'name' | 'mime'>,
): string | null {
  const ext = mediaExtOf(info)
  if (!ext) return null

  if (info.kind === 'image') {
    return (IMAGE_EXTS as readonly string[]).includes(ext)
      ? null
      : '图片仅支持 JPG、PNG 或 WebP 格式'
  }
  return (VIDEO_EXTS as readonly string[]).includes(ext)
    ? null
    : '视频仅支持 MP4 或 MOV 格式'
}
