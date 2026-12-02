import { describe, expect, it, vi } from 'vitest'

import { createAdminApi } from '../src/common/data/adminApi'
import { createHttpClient } from '../src/common/data/http'
import { validateWord } from '../src/modules/sensitive-words/logic/word'

describe('敏感词契约', () => {
  it('空白和超过 100 码点被拒绝，合法词条保留展示字符', () => {
    expect(() => validateWord('　 ')).toThrow('1 至 100')
    expect(() => validateWord('😀'.repeat(101))).toThrow('1 至 100')
    expect(validateWord('  Ａ' + '😀'.repeat(99) + '  ')).toBe('Ａ' + '😀'.repeat(99))
  })

  it('新增必须返回 201，停用使用专用 PATCH 且只提交 enabled', async () => {
    const enabled = {
      id: 17,
      word: '测试词',
      enabled: true,
      createdAt: '2026-12-02T01:00:00Z',
      updatedAt: '2026-12-02T01:00:00Z',
    }
    const fetch = vi
      .fn<typeof globalThis.fetch>()
      .mockResolvedValueOnce(Response.json({ code: 'OK', data: enabled }))
      .mockResolvedValueOnce(Response.json({ code: 'OK', data: enabled }, { status: 201 }))
      .mockResolvedValueOnce(Response.json({ code: 'OK', data: { ...enabled, enabled: false } }))
    const client = createAdminApi(
      createHttpClient({
        baseUrl: '/api/v1',
        fetch,
        getSession: () => ({ accessToken: 'test', version: 1 }),
        onUnauthorized: vi.fn(),
      }),
    )
    const input = { word: enabled.word, enabled: true }
    await expect(client.createSensitiveWord(input)).rejects.toMatchObject({
      code: 'INVALID_RESPONSE',
    })
    expect(await client.createSensitiveWord(input)).toEqual(enabled)
    await client.setSensitiveWordEnabled(enabled.id, false)
    expect(fetch.mock.calls[2]).toEqual([
      '/api/v1/admin/sensitive-words/17/status',
      expect.objectContaining({ method: 'PATCH', body: '{"enabled":false}' }),
    ])
  })
})
