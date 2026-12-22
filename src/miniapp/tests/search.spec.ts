import { beforeEach, describe, expect, it } from 'vitest'
import { installUniStub, type UniStub } from './helpers/uni-stub'
import { resetUnauthorizedThrottle } from '../src/api/http'
import { searchNatural, suggestPostText, suggestEntities } from '../src/api/search'
import { resetAuthStoreForTest } from '../src/stores/auth'

let stub: UniStub

beforeEach(() => {
  stub = installUniStub()
  resetAuthStoreForTest()
  stub.storage.clear()
  resetUnauthorizedThrottle()
})

function respondOk(data: unknown): void {
  stub.respond((request) => {
    request.success?.({ statusCode: 200, data: { code: 'OK', data, message: '' } })
  })
}

describe('searchNatural', () => {
  it('纯素材建议保留上传顺序，空草稿不发请求', async () => {
    expect(() => suggestPostText('  ')).toThrow()
    respondOk({ suggestedText: '校园', suggestedTags: [] })
    await suggestPostText('  ', ['校园'], 2, 'SUNNY', [32, 8])
    expect(stub.calls.requests).toHaveLength(1)
    expect(stub.calls.requests[0].data).toEqual({
      text: '', existingTags: ['校园'], maxTags: 2, style: 'SUNNY', mediaIds: [32, 8],
    })
  })
  it('发布建议独立等待 50 秒，关联建议保持 25 秒', async () => {
    respondOk({ suggestedText: '周末校园散步', suggestedTags: ['校园'] })
    await suggestPostText(' 校园散步 ', ['生活'], 3, 'LITERARY')
    expect(stub.calls.requests[0].timeout).toBe(50000)
    expect(stub.calls.requests[0].data).toEqual({ text: '校园散步', existingTags: ['生活'], maxTags: 3, style: 'LITERARY' })
    respondOk({ suggestions: [] })
    await suggestEntities('饭堂推荐')
    expect(stub.calls.requests[1].timeout).toBe(25000)
  })
  it('搜索专用超时为 25 秒，通用请求默认预算不受影响', async () => {
    respondOk({
      query: '食堂',
      engineMode: 'LLM',
      fallbackReason: null,
      parsedIntent: null,
      items: [],
      page: 1,
      pageSize: 10,
      total: 0,
      empty: true,
      emptyMessage: null,
    })
    await searchNatural({ query: '  食堂  ' })

    const request = stub.calls.requests[0]
    expect(request.method).toBe('POST')
    expect(request.url).toBe('http://127.0.0.1:8080/api/v1/search/natural')
    expect(request.timeout).toBe(25000)
    expect(request.data).toMatchObject({ query: '食堂', page: 1, pageSize: 10 })
  })
})
