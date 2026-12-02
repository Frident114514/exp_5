/*
行为：识别可用的 YYYY-MM-DD 日历日期并转换为日序号。
实现：使用 UTC 做日历运算，拒绝浏览器自动进位的日期。
*/
export function calendarDay(value: string): number | null {
  if (!/^\d{4}-\d{2}-\d{2}$/.test(value)) return null
  const date = new Date(value + 'T00:00:00Z')
  if (!Number.isFinite(date.getTime()) || date.toISOString().slice(0, 10) !== value) return null
  return date.getTime() / 86_400_000
}

/*
行为：读取某个时刻所在的北京时间自然日。
实现：用显式时区提取年月日，不依赖设备设置。
*/
export function beijingDay(instant = new Date()): string {
  const parts = new Intl.DateTimeFormat('en', {
    timeZone: 'Asia/Shanghai',
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
  }).formatToParts(instant)
  return ['year', 'month', 'day']
    .map((type) => parts.find((part) => part.type === type)?.value)
    .join('-')
}
