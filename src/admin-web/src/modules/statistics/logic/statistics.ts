import { beijingDay, calendarDay } from '../../../common/data/calendar'
import type { StatisticsQuery } from '../../../common/data/models'

/*
行为：建立统计查询，明确区分默认区间与用户选择。
实现：校验自然日、顺序和首尾均包含的 366 天上限，保留原日期字符串。
*/
export function buildStatisticsQuery(
  from: string,
  to: string,
  today = beijingDay(),
): StatisticsQuery {
  if (!from && !to) return {}
  const start = calendarDay(from)
  const end = calendarDay(to)
  if (start === null || end === null) throw new Error('请选择有效的开始和结束日期')
  if (start > end) throw new Error('开始日期不能晚于结束日期')
  if (to > today) throw new Error('结束日期不能晚于北京时间今天')
  if (end - start >= 366) throw new Error('日期范围最多包含 366 天')
  return { from, to }
}
