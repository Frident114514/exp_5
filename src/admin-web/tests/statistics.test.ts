import { effectScope, ref } from 'vue'
import { describe, expect, it, vi } from 'vitest'

import { createAdminApi } from '../src/common/data/adminApi'
import { beijingDay } from '../src/common/data/calendar'
import { ApiError, createHttpClient } from '../src/common/data/http'
import type { StatisticsResult } from '../src/common/data/models'
import { buildStatisticsQuery } from '../src/modules/statistics/logic/statistics'
import { useStatistics } from '../src/modules/statistics/logic/useStatistics'

const statistics: StatisticsResult = {
  timezone: 'Asia/Shanghai',
  trackingStartedAt: '2026-11-26T16:20:00Z',
  totals: { userCount: 1, postCount: 2, commentCount: 3, ratingCount: 4 },
  daily: [
    { date: '2026-11-26', newUsers: 0, newPosts: 0, activeUsers: null },
    { date: '2026-11-27', newUsers: 1, newPosts: 0, activeUsers: 0 },
  ],
}

describe('统计 API 与查询', () => {
  it('按北京自然日校验闰日、范围、未来日期及默认请求', () => {
    expect(beijingDay(new Date('2026-12-01T16:05:00Z'))).toBe('2026-12-02')
    expect(buildStatisticsQuery('', '', '2026-12-02')).toEqual({})
    expect(buildStatisticsQuery('2024-02-29', '2025-02-28', '2026-12-02')).toEqual({
      from: '2024-02-29',
      to: '2025-02-28',
    })
    expect(() => buildStatisticsQuery('2024-02-29', '2025-03-01', '2026-12-02')).toThrow('366')
    expect(() => buildStatisticsQuery('2026-02-29', '2026-03-01', '2026-12-02')).toThrow('有效')
    expect(() => buildStatisticsQuery('2026-12-02', '2026-12-03', '2026-12-02')).toThrow('今天')
    expect(() => buildStatisticsQuery('2026-12-02', '2026-12-01', '2026-12-02')).toThrow('晚于结束')
  })

  it('解析并保留活跃未知值和实际零，拒绝缺日或把历史未知当成零', async () => {
    const fetch = vi.fn<typeof globalThis.fetch>()
    const http = createHttpClient({
      baseUrl: '/api/v1',
      fetch,
      getSession: () => ({ accessToken: 'test', version: 1 }),
      onUnauthorized: vi.fn(),
    })
    const api = createAdminApi(http)
    const params = { from: '2026-11-26', to: '2026-11-27' }
    fetch
      .mockResolvedValueOnce(Response.json({ code: 'OK', data: statistics }))
      .mockResolvedValueOnce(
        Response.json({ code: 'OK', data: { ...statistics, daily: statistics.daily.slice(1) } }),
      )
      .mockResolvedValueOnce(
        Response.json({
          code: 'OK',
          data: {
            ...statistics,
            daily: [
              { date: '2026-11-26', newUsers: 0, newPosts: 0, activeUsers: 0 },
              statistics.daily[1],
            ],
          },
        }),
      )
    expect((await api.getStatistics(params)).daily.map((day) => day.activeUsers)).toEqual([null, 0])
    expect(fetch.mock.calls[0]?.[0]).toBe('/api/v1/admin/statistics?from=2026-11-26&to=2026-11-27')
    await expect(api.getStatistics(params)).rejects.toMatchObject({ code: 'INVALID_RESPONSE' })
    await expect(api.getStatistics(params)).rejects.toMatchObject({ code: 'INVALID_RESPONSE' })
  })

  it('忽略旧范围的迟到结果，拒绝访问时清除图表数据', async () => {
    const scope = effectScope()
    let complete = (_value: StatisticsResult) => {}
    const load = vi
      .fn()
      .mockImplementationOnce(
        () => new Promise<StatisticsResult>((resolve) => (complete = resolve)),
      )
      .mockResolvedValueOnce(statistics)
      .mockRejectedValueOnce(new ApiError('无权限', 403))
    const state = scope.run(() => useStatistics(load, ref(1)))!
    const pending = state.run()
    await state.run({ from: '2026-11-26', to: '2026-11-27' })
    complete({ ...statistics, daily: [] })
    await pending
    expect(state.data.value).toEqual(statistics)
    await state.run()
    expect(state.forbidden.value).toBe(true)
    expect(state.data.value).toBeNull()
    scope.stop()
  })
})
