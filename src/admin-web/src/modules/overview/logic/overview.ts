import { calendarDay } from '../../../common/data/calendar'
import type { PageResult, StatisticsQuery, SensitiveWordRow } from '../../../common/data/models'

export type TrendRange = 7 | 30

/*
行为：建立总览趋势图的日期范围。
实现：以北京时间今天为结束日，向前取包含今天在内的指定天数。
*/
export function recentRange(days: TrendRange, today: string): StatisticsQuery {
  const end = calendarDay(today)
  if (end === null) throw new Error('无法确定当前日期')
  const start = new Date((end - days + 1) * 86_400_000).toISOString().slice(0, 10)
  return { from: start, to: today }
}

/*
行为：逐页统计启用中的敏感词数量。
实现：按每页 50 条读取到末页为止；词条超过可读上限时返回 null，由页面提示到列表查看。
*/
export async function countEnabledWords(
  load: (
    query: { page: number; pageSize: number },
    signal: AbortSignal,
  ) => Promise<PageResult<SensitiveWordRow>>,
  signal: AbortSignal,
  maxPages = 10,
): Promise<number | null> {
  let count = 0
  for (let page = 1; page <= maxPages; page += 1) {
    const result = await load({ page, pageSize: 50 }, signal)
    count += result.items.filter((item) => item.enabled).length
    if (page * result.pageSize >= result.total) return count
  }
  return null
}
