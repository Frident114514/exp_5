import { describe, expect, it, vi } from 'vitest'

import { ApiError } from '../src/common/data/http'
import type { SensitiveWordRow } from '../src/common/data/models'
import {
  createOperationLog,
  formatOperationTime,
  operationLabel,
} from '../src/common/logic/operationLog'
import { recentRange, countEnabledWords } from '../src/modules/overview/logic/overview'
import { postContentType, postMediaUrl } from '../src/modules/posts/logic/postDisplay'
import { batchToggleMessage, toggleWordsInBatch } from '../src/modules/sensitive-words/logic/batch'

const word = (id: number, enabled: boolean): SensitiveWordRow => ({
  id,
  word: `词${id}`,
  enabled,
  createdAt: '2026-12-01T00:00:00Z',
  updatedAt: '2026-12-01T00:00:00Z',
})

function memoryStorage() {
  const data = new Map<string, string>()
  return {
    getItem: (key: string) => data.get(key) ?? null,
    setItem: (key: string, value: string) => void data.set(key, value),
    removeItem: (key: string) => void data.delete(key),
  }
}

describe('第三周页面逻辑', () => {
  it('动态内容类型优先识别视频，缩略图只接受约定的同源地址', () => {
    const image = { id: 1, type: 'IMAGE' as const, url: '/api/v1/media/1/content' }
    const video = { id: 2, type: 'VIDEO' as const, url: '/api/v1/media/2/content' }
    expect(postContentType({ media: [] })).toBe('text')
    expect(postContentType({ media: [image] })).toBe('image')
    expect(postContentType({ media: [image, video] })).toBe('video')
    expect(postMediaUrl(image)).toBe('/api/v1/media/1/content')
    expect(postMediaUrl({ ...image, url: 'https://evil.example/1.png' })).toBeUndefined()
  })

  it('趋势范围包含今天并按北京时间的自然日计算', () => {
    expect(recentRange(7, '2026-12-09')).toEqual({ from: '2026-12-03', to: '2026-12-09' })
    expect(recentRange(30, '2026-01-02')).toEqual({ from: '2025-12-04', to: '2026-01-02' })
    expect(() => recentRange(7, '2026-02-30')).toThrow('无法确定当前日期')
  })

  it('启用词条数量逐页累计，超过可读上限时返回 null', async () => {
    const pages = [
      {
        items: Array.from({ length: 50 }, (_, index) => word(index, index % 2 === 0)),
        page: 1,
        pageSize: 50,
        total: 55,
      },
      {
        items: Array.from({ length: 5 }, (_, index) => word(50 + index, false)),
        page: 2,
        pageSize: 50,
        total: 55,
      },
    ]
    const load = vi.fn(async (query: { page: number }) => pages[query.page - 1]!)
    expect(await countEnabledWords(load, new AbortController().signal)).toBe(25)
    expect(load).toHaveBeenCalledTimes(2)
    load.mockClear()
    const endless = vi.fn(async () => ({
      items: [word(1, true)],
      page: 1,
      pageSize: 50,
      total: 1000,
    }))
    expect(await countEnabledWords(endless, new AbortController().signal, 2)).toBeNull()
    expect(endless).toHaveBeenCalledTimes(2)
  })

  it('批量切换分别记录成功、跳过、拒绝和待核对', async () => {
    const write = vi
      .fn<(id: number, enabled: boolean, signal: AbortSignal) => Promise<void>>()
      .mockImplementation(async (id) => {
        if (id === 2) throw new ApiError('敏感词不存在', 404, 'NOT_FOUND')
        if (id === 3) throw new ApiError('无法连接服务', 0, 'NETWORK_ERROR')
      })
    const result = await toggleWordsInBatch(
      [word(1, true), word(2, true), word(3, true), word(4, false)],
      false,
      write,
      new AbortController().signal,
    )
    expect(result.changed.map((item) => item.id)).toEqual([1])
    expect(result.skipped.map((item) => item.id)).toEqual([4])
    expect(result.failed).toEqual([{ word: '词2', reason: '敏感词不存在' }])
    expect(result.uncertain.map((item) => item.id)).toEqual([3])
    expect(write).toHaveBeenCalledTimes(3)
    expect(batchToggleMessage(result, false)).toBe(
      '已停用 1 个词条；1 个已是停用状态；1 个失败：词2（敏感词不存在）；1 个结果未确认，请刷新核对',
    )
  })

  it('操作记录只保留本次登录最近的操作，退出后清空', () => {
    const storage = memoryStorage()
    const log = createOperationLog(storage, 'operations')
    const at = new Date('2026-12-09T06:05:00Z')
    log.record({ action: 'DISABLE_USER', target: '同学甲' }, at)
    for (let index = 0; index < 25; index += 1) {
      log.record({ action: 'DELETE_POST', target: `#${index}` }, at)
    }
    expect(log.entries.value).toHaveLength(20)
    expect(log.entries.value[0]!.target).toBe('#24')
    expect(operationLabel('DELETE_POST')).toBe('删除动态')
    expect(operationLabel('UNKNOWN')).toBe('管理操作')
    const restored = createOperationLog(storage, 'operations')
    expect(restored.entries.value).toHaveLength(20)
    expect(restored.entries.value.at(-1)!.target).toBe('#5')
    restored.clear()
    expect(restored.entries.value).toEqual([])
    expect(storage.getItem('operations')).toBeNull()
  })

  it('损坏的存储按空记录处理，时间按北京时间显示', () => {
    const storage = memoryStorage()
    storage.setItem('operations', '[{"id":"x"}]')
    expect(createOperationLog(storage, 'operations').entries.value).toEqual([])
    expect(createOperationLog(null, 'operations').entries.value).toEqual([])
    expect(formatOperationTime('2026-12-09T06:05:00Z', '2026-12-09')).toBe('今天 14:05')
    expect(formatOperationTime('2026-12-09T06:05:00Z', '2026-12-10')).toBe('12-09 14:05')
  })
})
