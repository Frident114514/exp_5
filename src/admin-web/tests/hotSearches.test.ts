import { effectScope, nextTick, ref } from 'vue'
import { describe, expect, it, vi } from 'vitest'

import { createAdminApi } from '../src/common/data/adminApi'
import { ApiError, createHttpClient } from '../src/common/data/http'
import type { BlockedHotTerm, HotSearchResult } from '../src/common/data/models'
import {
  BLOCK_REASON_LIMIT,
  useHotSearch,
  validateBlockReason,
} from '../src/modules/hot-searches/logic/hotSearch'
import { postCoverUrl, postMediaUrl } from '../src/modules/posts/logic/postDisplay'

const hot: HotSearchResult = {
  windowDays: 7,
  windowStartDate: '2026-12-04',
  windowEndDate: '2026-12-10',
  generatedAt: '2026-12-10T03:30:00Z',
  items: [
    { rank: 1, term: '晚霞', heatCount: 18, lastSearchedAt: '2026-12-10T03:21:00Z' },
    { rank: 2, term: '食堂', heatCount: 12, lastSearchedAt: '2026-12-10T03:10:00Z' },
  ],
}
const blocked: BlockedHotTerm[] = [
  {
    term: '广告引流',
    normalizedTerm: '广告引流',
    reason: '广告',
    blockedBy: 9,
    createdAt: '2026-12-10T03:20:00Z',
  },
]
const envelope = (data: unknown, status = 200) =>
  Response.json({ code: 'OK', data, message: '' }, { status })

function client(fetch: ReturnType<typeof vi.fn<typeof globalThis.fetch>>) {
  return createAdminApi(
    createHttpClient({
      baseUrl: '/api/v1',
      fetch,
      getSession: () => ({ accessToken: 'test', version: 1 }),
      onUnauthorized: vi.fn(),
    }),
  )
}

describe('热搜接口契约', () => {
  it('读取热搜榜和已屏蔽词，名次必须从 1 连续排列', async () => {
    const fetch = vi
      .fn<typeof globalThis.fetch>()
      .mockResolvedValueOnce(envelope(hot))
      .mockResolvedValueOnce(envelope({ items: blocked }))
      .mockResolvedValueOnce(envelope({ ...hot, items: [{ ...hot.items[1]!, rank: 5 }] }))
      .mockResolvedValueOnce(envelope({ items: [{ term: '缺少字段' }] }))
    const api = client(fetch)
    expect(await api.getHotSearches()).toEqual(hot)
    expect(await api.listBlockedHotTerms()).toEqual(blocked)
    expect(fetch.mock.calls[0]![0]).toBe('/api/v1/search/hot')
    expect(fetch.mock.calls[1]![0]).toBe('/api/v1/admin/search/hot/blocked')
    await expect(api.getHotSearches()).rejects.toMatchObject({ code: 'INVALID_RESPONSE' })
    await expect(api.listBlockedHotTerms()).rejects.toMatchObject({ code: 'INVALID_RESPONSE' })
  })

  it('屏蔽和恢复都明确提交 blocked，返回状态不一致时报告错误', async () => {
    const fetch = vi
      .fn<typeof globalThis.fetch>()
      .mockResolvedValueOnce(envelope({ normalizedTerm: '食堂', blocked: true, reason: '广告' }))
      .mockResolvedValueOnce(envelope({ normalizedTerm: '食堂', blocked: false, reason: '' }))
      .mockResolvedValueOnce(envelope({ normalizedTerm: '食堂', blocked: false, reason: '' }))
    const api = client(fetch)
    expect(await api.setHotTermBlocked('食堂', true, ' 广告 ')).toEqual({
      normalizedTerm: '食堂',
      blocked: true,
      reason: '广告',
    })
    expect(JSON.parse(String(fetch.mock.calls[0]![1]?.body))).toEqual({
      term: '食堂',
      blocked: true,
      reason: ' 广告 ',
    })
    await expect(api.setHotTermBlocked('食堂', true, '广告')).rejects.toMatchObject({
      code: 'INVALID_RESPONSE',
    })
    await api.setHotTermBlocked('食堂', false, '')
    expect(JSON.parse(String(fetch.mock.calls[2]![1]?.body))).toEqual({
      term: '食堂',
      blocked: false,
      reason: '',
    })
  })
})

describe('热搜页面逻辑', () => {
  it('屏蔽原因不能为空且不超过上限', () => {
    expect(() => validateBlockReason(' 　')).toThrow(`1 至 ${BLOCK_REASON_LIMIT}`)
    expect(() => validateBlockReason('原'.repeat(BLOCK_REASON_LIMIT + 1))).toThrow(
      `1 至 ${BLOCK_REASON_LIMIT}`,
    )
    expect(validateBlockReason('  广告引流  ')).toBe('广告引流')
  })

  it('两个列表并行读取，其中一个失败不影响另一个，切换会话后清空', async () => {
    const scope = effectScope()
    const version = ref(0)
    const state = scope.run(() =>
      useHotSearch(
        async () => hot,
        async () => {
          throw new ApiError('当前账号无权访问管理数据', 403, 'FORBIDDEN')
        },
        version,
      ),
    )!
    await state.reload()
    expect(state.hot.value).toEqual(hot)
    expect(state.blocked.value).toBeNull()
    expect(state.blockedError.value).toContain('无权')
    expect(state.forbidden.value).toBe(true)
    expect(state.loading.value).toBe(false)

    version.value += 1
    await nextTick()
    expect(state.hot.value).toBeNull()
    expect(state.blockedError.value).toBe('')
    expect(state.forbidden.value).toBe(false)
    scope.stop()
  })

  it('列表缩略图使用封面地址，并且只在媒体地址符合约定时生成', () => {
    const media = { id: 55, type: 'VIDEO' as const, url: '/api/v1/media/55/content' }
    expect(postMediaUrl(media)).toBe('/api/v1/media/55/content')
    expect(postCoverUrl(media)).toBe('/api/v1/media/55/cover')
    expect(postCoverUrl({ ...media, url: 'https://evil.example/55.mp4' })).toBeUndefined()
  })
})
