import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { uploadMedia } from '../src/api/media'
import { installUniStub, type UniStub } from './helpers/uni-stub'

let stub: UniStub
let xhrRequests: { method: string; url: string; body: Blob; headers: Record<string, string> }[]
let failPartTwoRemaining = 0
let uploadedParts: number[]

class FakeXhr {
  upload: { onprogress: ((event: ProgressEvent) => void) | null } = { onprogress: null }
  status = 200
  responseText = ''
  timeout = 0
  method = ''
  url = ''
  headers: Record<string, string> = {}
  onload: (() => void) | null = null
  onerror: (() => void) | null = null
  ontimeout: (() => void) | null = null
  onabort: (() => void) | null = null

  open(method: string, url: string): void {
    this.method = method
    this.url = url
  }

  setRequestHeader(name: string, value: string): void {
    this.headers[name] = value
  }

  send(form: FormData): void {
    const body = form.get('file') as Blob
    xhrRequests.push({ method: this.method, url: this.url, body, headers: this.headers })
    const part = Number(this.url.match(/parts\/(\d+)$/)?.[1])
    if (part === 2 && failPartTwoRemaining > 0) {
      failPartTwoRemaining -= 1
      this.status = 503
      this.responseText = JSON.stringify({ code: 'UNKNOWN_ERROR', message: 'temporary' })
      this.onload?.()
      return
    }
    if (part) uploadedParts.push(part)
    this.upload.onprogress?.({ lengthComputable: true, total: body.size, loaded: Math.ceil(body.size / 2) } as ProgressEvent)
    this.responseText = JSON.stringify({ code: 'OK', data: null, message: '' })
    this.onload?.()
  }
}

beforeEach(() => {
  xhrRequests = []
  failPartTwoRemaining = 0
  uploadedParts = []
  stub = installUniStub({
    respond: (request) => {
      if (request.url.endsWith('/media/multipart/init')) {
        request.success?.({
          statusCode: 200,
          data: { code: 'OK', data: { uploadId: 'upload-test', maxPartBytes: 10 * 1024 * 1024 } },
        })
        return
      }
      if (request.url.endsWith('/media/multipart/upload-test/complete')) {
        request.success?.({
          statusCode: 200,
          data: {
            code: 'OK',
            data: { mediaId: 1, type: 'VIDEO', url: '/api/v1/media/1/content', status: 'PENDING' },
          },
        })
        return
      }
      if (request.url.endsWith('/media/multipart/upload-test')) {
        request.success?.({ statusCode: 200, data: { code: 'OK', data: { missingParts: [2] } } })
        return
      }
      request.success?.({ statusCode: 200, data: { code: 'OK', data: null } })
    },
  })
  vi.stubGlobal('XMLHttpRequest', FakeXhr)
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue({
    blob: () => Promise.resolve(new Blob([new Uint8Array(1024 * 1024 + 1)], { type: 'video/mp4' })),
  }))
})

afterEach(() => {
  vi.unstubAllGlobals()
})

describe('H5 大视频分片上传', () => {
  it('按 1 MiB 表单分片，并在首片传输期间持续报告进度', async () => {
    const progress: number[] = []
    const result = await uploadMedia('blob:video-test', (percent) => progress.push(percent), 'probe.mp4')

    expect(result.mediaId).toBe(1)
    expect(xhrRequests.map((request) => request.method)).toEqual(['POST', 'POST'])
    expect(xhrRequests.map((request) => request.body.size)).toEqual([1024 * 1024, 1])
    expect(xhrRequests.every((request) => request.headers['Content-Type'] === undefined)).toBe(true)
    expect(progress.some((percent) => percent > 0 && percent < 99)).toBe(true)
    expect(progress.at(-1)).toBe(99)
    expect(stub.calls.requests[0]?.data).toMatchObject({ totalParts: 2 })
  })

  it('分片失败后查询会话，只补传缺失分片', async () => {
    failPartTwoRemaining = 3
    await uploadMedia('blob:video-test', undefined, 'probe.mp4')

    expect(stub.calls.requests.some((request) => request.url.endsWith('/media/multipart/upload-test'))).toBe(true)
    expect(uploadedParts).toEqual([1, 2])
    expect(xhrRequests.filter((request) => request.url.endsWith('/parts/1'))).toHaveLength(1)
    expect(xhrRequests.filter((request) => request.url.endsWith('/parts/2'))).toHaveLength(4)
  })
})
