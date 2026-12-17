import { beforeEach, describe, expect, it } from 'vitest'
import { installUniStub, type UniStub } from './helpers/uni-stub'
import { resetUnauthorizedThrottle } from '../src/api/http'
import { addPostComment, getMyPostStats } from '../src/api/interaction'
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

describe('addPostComment', () => {
  it('纯文字评论保持旧请求形状', async () => {
    respondOk({ id: 1, author: { id: 2, nickname: '同学' }, content: '好看', createdAt: '2026-12-17T00:00:00Z' })
    await addPostComment(5, '好看')

    const request = stub.calls.requests[0]
    expect(request.method).toBe('POST')
    expect(request.url).toBe('http://127.0.0.1:8080/api/v1/posts/5/comments')
    expect(request.data).toEqual({ content: '好看' })
  })

  it('带图评论发送 imageIds 与 clientRequestId，空正文也允许', async () => {
    respondOk({ id: 2, author: { id: 2, nickname: '同学' }, content: '', createdAt: '2026-12-17T00:00:00Z' })
    await addPostComment(5, '', { imageIds: [21, 22], clientRequestId: 'mobile-1' })

    expect(stub.calls.requests[0].data).toEqual({
      content: '',
      imageIds: [21, 22],
      clientRequestId: 'mobile-1',
    })
  })

  it('超过 3 张图片直接拒绝，不发请求', async () => {
    await expect(addPostComment(5, '校园', { imageIds: [1, 2, 3, 4] })).rejects.toThrow(
      '最多选择三张图片',
    )
    expect(stub.calls.requests).toHaveLength(0)
  })
})

describe('getMyPostStats', () => {
  it('GET /users/me/post-stats，仅读取本人聚合接口', async () => {
    respondOk({
      totalLikes: 10,
      totalComments: 3,
      rating: { average: 4.5, count: 2 },
      ratingCount: 2,
      badges: [],
    })
    await getMyPostStats()

    const request = stub.calls.requests[0]
    expect(request.method).toBe('GET')
    expect(request.url).toBe('http://127.0.0.1:8080/api/v1/users/me/post-stats')
  })
})
