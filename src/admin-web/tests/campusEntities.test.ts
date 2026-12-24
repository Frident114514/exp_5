import { describe, expect, it, vi } from 'vitest'

import { createAdminApi } from '../src/common/data/adminApi'
import { approveBatch, collectPending } from '../src/modules/campus-entities/logic/batchReview'
import { ApiError, createHttpClient } from '../src/common/data/http'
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
  it('管理列表读取后端平铺预约字段，部分缺失不能被误当成无预约', async () => {
    const { appointment, ...rest } = post
    const item = {
      ...rest,
      ...appointment,
      visibilityStatus: 'PUBLIC',
      businessStatus: 'DEADLINE_PASSED',
    }
    const fetch = vi.fn<typeof globalThis.fetch>()
    const page = (value: unknown) => envelope({ items: [value], page: 1, pageSize: 10, total: 1 })
    fetch
      .mockResolvedValueOnce(page(item))
      .mockResolvedValueOnce(page({ ...item, deadline: null }))
      .mockResolvedValueOnce(
        page({ ...rest, publishAt: null, deadline: null, capacity: null, remainingCount: null }),
      )
    const api = client(fetch)
    const query = { page: 1, pageSize: 10 }
    expect((await api.listPosts(query)).items[0]).toMatchObject({
      appointment,
      visibilityStatus: 'PUBLIC',
      businessStatus: 'DEADLINE_PASSED',
    })
    await expect(api.listPosts(query)).rejects.toMatchObject({ code: 'INVALID_RESPONSE' })
    expect((await api.listPosts(query)).items[0]?.appointment).toBeNull()
  })

  it('周榜保留后端给出的分数，菜品与老师红黑榜按服务端分页查询', async () => {
    const data = {
      weekStart: '2026-12-14',
      weekEnd: '2026-12-21',
      items: [{ rank: 1, postId: 12, score: -1 }],
    }
    const row = {
      rank: 11,
      entity: { id: 21, name: '示例教师', type: 'TEACHER' },
      contributionAverage: -0.2,
      ratingAverage: 2.1,
      ratingCount: 6,
    }
    const query = { type: 'TEACHER', direction: 'BLACK', page: 2, pageSize: 10 } as const
    const fetch = vi
      .fn<typeof globalThis.fetch>()
      .mockResolvedValueOnce(envelope(data))
      .mockResolvedValueOnce(envelope({ items: [row], page: 2, pageSize: 10, total: 11 }))
      .mockResolvedValueOnce(
        envelope({ items: [{ ...row, ratingCount: 4 }], page: 2, pageSize: 10, total: 11 }),
      )
    const api = client(fetch)
    expect(await api.getWeeklyRanking()).toEqual(data)
    const list = await api.listCampusRanks(query)
    expect(list.items[0]).toMatchObject({ rank: 11, name: '示例教师', ratingCount: 6 })
    expect(fetch.mock.calls[1]?.[0]).toBe(
      '/api/v1/rankings/campus?type=TEACHER&direction=BLACK&page=2&pageSize=10',
    )
    await expect(api.listCampusRanks(query)).rejects.toMatchObject({ code: 'INVALID_RESPONSE' })
  })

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

  it('预约详情按动态解析预约 ID，区分物品库存和报名名额，拒绝串帖响应', async () => {
    const link = { postId: 101, appointmentId: 77 }
    const details = {
      id: 77,
      postId: 101,
      approvedCount: 3,
      pendingCount: 2,
      remainingCount: 1,
      itemInventory: 8,
      conditionVersion: 4,
      slotPolicyNotice: '审核通过后才占名额',
    }
    const fetch = vi
      .fn<typeof globalThis.fetch>()
      .mockResolvedValueOnce(envelope(link))
      .mockResolvedValueOnce(envelope(details))
      .mockResolvedValueOnce(envelope(link))
      .mockResolvedValueOnce(envelope({ ...details, postId: 102 }))
    const api = client(fetch)
    expect(await api.getAppointmentDetails(101)).toMatchObject({
      remainingCount: 1,
      itemInventory: 8,
      pendingCount: 2,
    })
    expect(fetch.mock.calls.slice(0, 2).map((call) => call[0])).toEqual([
      '/api/v1/mutual-aid/posts/101',
      '/api/v1/appointments/77',
    ])
    await expect(api.getAppointmentDetails(101)).rejects.toMatchObject({ code: 'INVALID_RESPONSE' })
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

describe('批量审核', () => {
  const rows = Array.from({ length: 51 }, (_, i) => ({ ...entity, id: i + 1 }))
  const signal = new AbortController().signal
  it('按类型跨页取齐后提交，冲突计为失败并继续', async () => {
    const list = vi
      .fn()
      .mockResolvedValueOnce({ total: 51, items: rows.slice(0, 50) })
      .mockResolvedValueOnce({ total: 51, items: rows.slice(50) })
    const batch = await collectPending(list, 'DISH', signal)
    expect(list).toHaveBeenLastCalledWith(
      { type: 'DISH', status: 'PENDING', page: 2, pageSize: 50 },
      signal,
    )
    const review = vi.fn().mockRejectedValueOnce(new ApiError('已处理', 409))
    expect(await approveBatch(batch, review, signal, vi.fn())).toEqual({
      success: 50,
      failed: 1,
      uncertain: 0,
      remaining: 0,
    })
    expect(review).toHaveBeenCalledTimes(51)
    expect(review).toHaveBeenLastCalledWith(51, 'APPROVE', '', signal)
  })
  it('列表变化、跨类型或状态异常时不给出可提交列表', async () => {
    for (const items of [
      [entity, entity],
      [{ ...entity, type: 'TEACHER' }],
      [{ ...entity, status: 'APPROVED' }],
    ]) {
      await expect(
        collectPending(vi.fn().mockResolvedValue({ total: items.length, items }), 'DISH', signal),
      ).rejects.toThrow('列表已变化')
    }
    expect(
      await collectPending(vi.fn().mockResolvedValue({ total: 0, items: [] }), undefined, signal),
    ).toEqual([])
  })
  it('权限失效和断网均停止，区别失败和待核对', async () => {
    for (const status of [403, 0]) {
      const review = vi.fn().mockRejectedValue(new ApiError('错误', status))
      expect(await approveBatch(rows, review, signal, vi.fn())).toEqual({
        success: 0,
        failed: status ? 1 : 0,
        uncertain: status ? 0 : 1,
        remaining: 50,
      })
      expect(review).toHaveBeenCalledTimes(1)
    }
  })
  it('离开页面停止后续提交', async () => {
    const request = new AbortController()
    const review = vi.fn().mockImplementation(async () => request.abort())
    await approveBatch(rows, review, request.signal, vi.fn())
    expect(review).toHaveBeenCalledTimes(1)
  })
})
