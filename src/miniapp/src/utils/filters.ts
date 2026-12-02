/**
 * 广场筛选条件（M07 第二周）
 *
 * 只实现契约里明确存在的筛选：日期范围 from/to（YYYY-MM-DD，按北京时间自然日、含起止）
 * 与单标签 tag（specs/contracts/api.md U04/U05）。
 *
 * 作者、好友维度没有对应请求参数，页面不提供入口，也不伪造字段；
 * 待 M02/M05 在契约中补 `GET /posts` 的作者/好友过滤参数后再接入。
 */

export interface FeedFilters {
  /** YYYY-MM-DD，空串表示不筛选。 */
  from: string
  to: string
  /** 单标签，空串表示不筛选。 */
  tag: string
}

export const EMPTY_FILTERS: FeedFilters = { from: '', to: '', tag: '' }

const DATE_PATTERN = /^(\d{4})-(\d{2})-(\d{2})$/

/** 严格校验 YYYY-MM-DD，拒绝 2026-02-30 这类不存在的日期。 */
export function isValidDate(value: string): boolean {
  const match = DATE_PATTERN.exec(value)
  if (!match) return false
  const year = Number(match[1])
  const month = Number(match[2])
  const day = Number(match[3])
  const date = new Date(Date.UTC(year, month - 1, day))
  return (
    date.getUTCFullYear() === year &&
    date.getUTCMonth() === month - 1 &&
    date.getUTCDate() === day
  )
}

/** 契约规定 from 不得晚于 to；任一非空值非法时也视为非法范围。 */
export function isValidDateRange(from: string, to: string): boolean {
  if (from && !isValidDate(from)) return false
  if (to && !isValidDate(to)) return false
  if (from && to && from > to) return false
  return true
}

/** 去空白、丢弃非法日期；标签保留为空串表示不筛选。 */
export function normalizeFilters(input?: Partial<FeedFilters> | null): FeedFilters {
  const from = (input?.from ?? '').trim()
  const to = (input?.to ?? '').trim()
  const tag = (input?.tag ?? '').trim()
  return {
    from: isValidDate(from) ? from : '',
    to: isValidDate(to) ? to : '',
    tag,
  }
}

export function hasActiveFilters(filters: FeedFilters): boolean {
  return Boolean(filters.from || filters.to || filters.tag)
}

/** 只把非空条件放进请求，避免 `?from=&tag=` 这类空参数。 */
export function buildPostFilterQuery(filters: FeedFilters): { from?: string; to?: string; tag?: string } {
  const normalized = normalizeFilters(filters)
  if (!isValidDateRange(normalized.from, normalized.to)) {
    return {}
  }
  const query: { from?: string; to?: string; tag?: string } = {}
  if (normalized.from) query.from = normalized.from
  if (normalized.to) query.to = normalized.to
  if (normalized.tag) query.tag = normalized.tag
  return query
}

/** 页头展示当前筛选，例如 “2026-11-01 至 2026-11-30 · #校园”。 */
export function filterSummary(filters: FeedFilters): string {
  const parts: string[] = []
  if (filters.from && filters.to) parts.push(filters.from + ' 至 ' + filters.to)
  else if (filters.from) parts.push(filters.from + ' 起')
  else if (filters.to) parts.push('截至 ' + filters.to)
  if (filters.tag) parts.push('#' + filters.tag)
  return parts.join(' · ')
}

export interface EmptyStateText {
  title: string
  description: string
  actionText: string
}

/**
 * 空结果必须区分“平台还没有动态”和“当前条件没有命中”：
 * 前者引导等待/刷新，后者引导调整或清空筛选（验收要求）。
 */
export function emptyStateText(filters: FeedFilters): EmptyStateText {
  if (hasActiveFilters(filters)) {
    return {
      title: '没有符合条件的结果',
      description: '试试调整日期或标签，或清空筛选后重新查看',
      actionText: '清空筛选',
    }
  }
  return {
    title: '还没有动态',
    description: '等第一位同学发布动态后，这里就会出现内容',
    actionText: '刷新试试',
  }
}
