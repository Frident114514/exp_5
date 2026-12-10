import { describe, expect, it, vi } from 'vitest'

import { createAdminApi } from '../src/common/data/adminApi'
import { createHttpClient } from '../src/common/data/http'
import type { CampusEntityRow, PostRow } from '../src/common/data/models'
import { buildPostQuery } from '../src/common/logic/query'
import {
  entityCoverUrl,
  entityDetail,
  validateReviewReason,
} from '../src/modules/campus-entities/logic/campusEntities'

const base = {
  author: { id: 2, nickname: '林晓' },
  text: '周六打球缺人',
  media: [],
  tags: ['校园'],
  createdAt: '2026-12-10T04:30:00Z',
  updatedAt: '2026-12-10T04:30:00Z',
  rating: { average: null, count: 0 },
}
const post: PostRow = {
  ...base,
  id: 101,
  kind: 'HELP_WANTED',
  aidStatus: null,
  appointment: {
    publishAt: '2026-12-10T01:00:00Z',
    deadline: '2026-12-12T10:00:00Z',
    capacity: 4,
    remainingCount: 2,
  },
}
const entity: CampusEntityRow = {
  id: 14,
  type: 'DISH',
  name: '黄焖鸡米饭',
  campus: '粤海校区',
  cafeteria: '南区食堂',
  floor: '二楼',
  department: null,
  imageUrl: '/api/v1/media/601/content',
  locationDescription: '3 号窗口',
  status: 'PENDING',
  rating: { average: null, count: 0 },
  submittedBy: 4,
  createdAt: '2026-12-10T02:10:00Z',
  updatedAt: '2026-12-10T02:10:00Z',
  reviewedBy: null,
  reviewedAt: null,
  reviewReason: null,
}
const wireEntity = (row: CampusEntityRow) => {
  const { submittedBy, createdAt, updatedAt, reviewedBy, reviewedAt, reviewReason, ...rest } = row
  return {
    entity: rest,
    submittedBy,
    createdAt,
    updatedAt,
    reviewedBy,
    reviewedAt,
    reviewReason,
  }
}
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

describe('第三周业务字段契约', () => {
  it('动态列表接受类型、求助状态和预约字段，剩余库存超过名额时拒绝', async () => {
    const fetch = vi
      .fn<typeof globalThis.fetch>()
      .mockResolvedValueOnce(envelope({ items: [post], page: 1, pageSize: 10, total: 1 }))
      .mockResolvedValueOnce(
        envelope({
          items: [{ ...post, appointment: { ...post.appointment!, remainingCount: 5 } }],
          page: 1,
          pageSize: 10,
          total: 1,
        }),
      )
      .mockResolvedValueOnce(
        envelope({
          items: [{ ...base, id: 7, kind: 'UNKNOWN', aidStatus: null, appointment: null }],
          page: 1,
          pageSize: 10,
          total: 1,
        }),
      )
    const api = client(fetch)
    expect((await api.listPosts({ page: 1, pageSize: 10 })).items[0]).toEqual(post)
    await expect(api.listPosts({ page: 1, pageSize: 10 })).rejects.toMatchObject({
      code: 'INVALID_RESPONSE',
    })
    await expect(api.listPosts({ page: 1, pageSize: 10 })).rejects.toMatchObject({
      code: 'INVALID_RESPONSE',
    })
  })

  it('求助状态只在类型为求助时发送', () => {
    const filters = { keyword: '', authorId: '', from: '', to: '', tag: '' }
    expect(buildPostQuery({ ...filters, kind: 'HELP', aidStatus: 'UNRESOLVED' })).toMatchObject({
      kind: 'HELP',
      aidStatus: 'UNRESOLVED',
    })
    expect(buildPostQuery({ ...filters, kind: 'LOST_FOUND', aidStatus: 'RESOLVED' })).toMatchObject(
      {
        kind: 'LOST_FOUND',
        aidStatus: undefined,
      },
    )
    expect(buildPostQuery(filters)).toMatchObject({ kind: undefined, aidStatus: undefined })
  })

  it('条目列表解析嵌套的条目和审核信息，审核人与时间不配对时拒绝', async () => {
    const fetch = vi
      .fn<typeof globalThis.fetch>()
      .mockResolvedValueOnce(
        envelope({ items: [wireEntity(entity)], page: 1, pageSize: 10, total: 1 }),
      )
      .mockResolvedValueOnce(
        envelope({
          items: [wireEntity({ ...entity, reviewedBy: 1, reviewedAt: null })],
          page: 1,
          pageSize: 10,
          total: 1,
        }),
      )
    const api = client(fetch)
    expect(
      (await api.listCampusEntities({ status: 'PENDING', page: 1, pageSize: 10 })).items[0],
    ).toEqual(entity)
    expect(fetch.mock.calls[0]![0]).toBe(
      '/api/v1/admin/campus-entities?status=PENDING&page=1&pageSize=10',
    )
    await expect(api.listCampusEntities({ page: 1, pageSize: 10 })).rejects.toMatchObject({
      code: 'INVALID_RESPONSE',
    })
  })

  it('通过时不发送理由，拒绝时携带理由，返回状态不一致时报告错误', async () => {
    const fetch = vi
      .fn<typeof globalThis.fetch>()
      .mockResolvedValueOnce(envelope({ id: 14, status: 'APPROVED' }))
      .mockResolvedValueOnce(envelope({ id: 14, status: 'APPROVED' }))
      .mockResolvedValueOnce(envelope({ id: 14, status: 'REJECTED' }))
    const api = client(fetch)
    await api.reviewCampusEntity(14, 'APPROVE', '')
    expect(JSON.parse(String(fetch.mock.calls[0]![1]?.body))).toEqual({ decision: 'APPROVE' })
    await expect(api.reviewCampusEntity(14, 'REJECT', '信息有误')).rejects.toMatchObject({
      code: 'INVALID_RESPONSE',
    })
    expect(JSON.parse(String(fetch.mock.calls[1]![1]?.body))).toEqual({
      decision: 'REJECT',
      reason: '信息有误',
    })
    await api.reviewCampusEntity(14, 'REJECT', '信息有误')
  })
})

describe('条目审核逻辑', () => {
  it('拒绝理由为 1 至 500 个字符', () => {
    expect(() => validateReviewReason(' 　')).toThrow('1 至 500')
    expect(() => validateReviewReason('原'.repeat(501))).toThrow('1 至 500')
    expect(validateReviewReason('  信息有误  ')).toBe('信息有误')
  })

  it('菜品按校区、饭堂和楼层区分，老师按院系区分', () => {
    expect(entityDetail(entity)).toBe('粤海校区 · 南区食堂 · 二楼')
    expect(entityDetail({ ...entity, type: 'TEACHER', department: '计算机学院' })).toBe(
      '计算机学院',
    )
    expect(entityDetail({ ...entity, campus: null, cafeteria: null, floor: null })).toBe('')
  })

  it('条目图片只接受项目媒体地址，并改用封面', () => {
    expect(entityCoverUrl('/api/v1/media/601/content')).toBe('/api/v1/media/601/cover')
    expect(entityCoverUrl('https://evil.example/a.jpg')).toBeUndefined()
    expect(entityCoverUrl(null)).toBeUndefined()
  })
})
