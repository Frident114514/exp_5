import type { AidStatus, PostKind, PostRow } from '../../../common/data/models'

export type PostContentType = 'text' | 'image' | 'video'

export const CONTENT_TYPE_LABELS: Record<PostContentType, string> = {
  text: '纯文字',
  image: '图片',
  video: '视频',
}

export const POST_KIND_OPTIONS: { value: PostKind; label: string }[] = [
  { value: 'NORMAL', label: '普通' },
  { value: 'HELP', label: '求助' },
  { value: 'HELP_WANTED', label: '缺人' },
  { value: 'LOST_FOUND', label: '失物招领' },
]

export const POST_KIND_LABELS: Record<PostKind, string> = Object.fromEntries(
  POST_KIND_OPTIONS.map((option) => [option.value, option.label]),
) as Record<PostKind, string>

export const AID_STATUS_OPTIONS: { value: AidStatus; label: string }[] = [
  { value: 'UNRESOLVED', label: '未解决' },
  { value: 'RESOLVED', label: '已解决' },
]

export const AID_STATUS_LABELS: Record<AidStatus, string> = Object.fromEntries(
  AID_STATUS_OPTIONS.map((option) => [option.value, option.label]),
) as Record<AidStatus, string>

export const VISIBILITY_LABELS = {
  PUBLIC: '已公开',
  SCHEDULED: '待公开',
  HIDDEN: '已隐藏',
} as const

/** 行为：显示适用于当前动态类型的状态。实现：将服务端状态映射成用户使用的名称。 */
export function businessStatusLabel(post: PostRow): string {
  const state = post.businessStatus ?? post.aidStatus
  if (!state) return ''
  if (post.kind === 'HELP' && (state === 'RESOLVED' || state === 'UNRESOLVED'))
    return AID_STATUS_LABELS[state]
  if (post.kind === 'LOST_FOUND') {
    if (state === 'OPEN') return '寻找中'
    if (state === 'RESOLVED') return '已找回'
    if (state === 'CLOSED') return '已关闭'
  }
  if (post.kind === 'HELP_WANTED') {
    if (state === 'OPEN') return '招募中'
    if (state === 'FULL') return '已满员'
    if (state === 'DEADLINE_PASSED') return '已截止'
    if (state === 'CLOSED' || state === 'RESOLVED') return '已结束'
  }
  return ''
}

export const POST_KIND_TAG_TYPES: Record<PostKind, 'info' | 'warning' | 'danger' | 'primary'> = {
  NORMAL: 'info',
  HELP: 'danger',
  HELP_WANTED: 'warning',
  LOST_FOUND: 'primary',
}

/*
行为：把预约信息整理成列表中的一行文字。
实现：时间按北京时间显示，名额和剩余库存直接使用服务端返回的数字。
*/
export function appointmentSummary(appointment: PostRow['appointment'], kind?: PostKind): string {
  if (!appointment) return ''
  if (kind === 'LOST_FOUND') return `公开 ${formatShortTime(appointment.publishAt)}`
  return `开放 ${formatShortTime(appointment.publishAt)} · 截止 ${formatShortTime(appointment.deadline)} · 名额 ${appointment.capacity} · 剩余 ${appointment.remainingCount}`
}

/*
行为：生成列表中较短的预约时间文字。
实现：省略年份，按北京时间显示月、日、时、分，避免一行文字过长。
*/
export function formatShortTime(timestamp: string): string {
  const parts = new Intl.DateTimeFormat('zh-CN', {
    timeZone: 'Asia/Shanghai',
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
    hour12: false,
  }).formatToParts(new Date(timestamp))
  const read = (type: Intl.DateTimeFormatPartTypes) =>
    parts.find((part) => part.type === type)?.value
  return `${read('month')}-${read('day')} ${read('hour')}:${read('minute')}`
}

/*
行为：判断一条动态在列表中的内容类型。
实现：含视频即按视频展示，其次为图片，没有媒体时为纯文字。
*/
export function postContentType(post: Pick<PostRow, 'media'>): PostContentType {
  if (post.media.some((item) => item.type === 'VIDEO')) return 'video'
  return post.media.length ? 'image' : 'text'
}

/*
行为：限制列表缩略图只读取当前媒体的同源内容。
实现：列表地址须与媒体 ID 的约定路径完全一致，其他地址不交给浏览器请求。
*/
export function postMediaUrl(item: PostRow['media'][number]): string | undefined {
  const path = `/api/v1/media/${item.id}/content`
  return item.url === path ? path : undefined
}

/*
行为：给出列表缩略图使用的封面地址。
实现：先核对内容地址与媒体 ID 一致，再按同一约定得到封面路径；图片和视频都由该接口返回小图。
*/
export function postCoverUrl(item: PostRow['media'][number]): string | undefined {
  return postMediaUrl(item) === undefined ? undefined : `/api/v1/media/${item.id}/cover`
}
