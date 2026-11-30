import { describe, expect, it } from 'vitest'
import { createClient, type HttpRequestOptions, type HttpResponseLike } from '../src/api/client.ts'
import { createInteractionApi } from '../src/api/interaction.ts'

function response(data: unknown, statusCode = 200): HttpResponseLike {
  return { statusCode, data }
}

function transportOf(responses: HttpResponseLike[]) {
  const calls: HttpRequestOptions[] = []
  const transport = async (options: HttpRequestOptions): Promise<HttpResponseLike> => {
    calls.push(options)
    return responses.shift() ?? response({ code: 'OK', data: null, message: '' })
  }
  return { calls, transport }
}

describe('interaction API contract', () => {
  it('uses the agreed paths, methods, payloads, pagination, and unwraps data', async () => {
    const { calls, transport } = transportOf([
      response({
        code: 'OK',
        data: { score: 3, rating: { average: 3, count: 1 } },
        message: '',
      }),
      response({
        code: 'OK',
        data: { id: 301, author: { id: 22, nickname: '小周' }, content: '很好看', createdAt: '2026-11-30T01:00:00Z' },
        message: '',
      }),
      response({
        code: 'OK',
        data: { items: [], page: 2, pageSize: 10, total: 0 },
        message: '',
      }),
    ])
    const api = createInteractionApi(createClient({ baseUrl: 'http://127.0.0.1:8080/api/v1', transport }))

    await expect(api.rate(7, 3)).resolves.toMatchObject({ score: 3 })
    await expect(api.addComment(7, '很好看')).resolves.toMatchObject({ id: 301 })
    await expect(api.comments(7, 2, 10)).resolves.toMatchObject({ page: 2, pageSize: 10 })

    expect(calls[0]).toMatchObject({
      url: 'http://127.0.0.1:8080/api/v1/posts/7/rating',
      method: 'PUT',
      data: { score: 3 },
    })
    expect(calls[1]).toMatchObject({
      url: 'http://127.0.0.1:8080/api/v1/posts/7/comments',
      method: 'POST',
      data: { content: '很好看' },
    })
    expect(calls[2]).toMatchObject({
      url: 'http://127.0.0.1:8080/api/v1/posts/7/comments?page=2&pageSize=10',
      method: 'GET',
    })
  })

  it.each([
    [400, 'VALIDATION_ERROR'],
    [401, 'UNAUTHENTICATED'],
    [403, 'FORBIDDEN'],
    [404, 'NOT_FOUND'],
  ] as const)('propagates %s interaction errors without hiding the server code', async (status, code) => {
    const { transport } = transportOf([
      response({ code, data: null, message: `server-${code}` }, status),
    ])
    const api = createInteractionApi(createClient({ baseUrl: 'http://localhost/api/v1', transport }))

    await expect(api.rate(7, 5)).rejects.toMatchObject({
      status,
      code,
      message: `server-${code}`,
    })
  })
})
