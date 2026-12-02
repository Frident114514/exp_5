import { describe, expect, it, vi } from 'vitest'
import { usePostList } from '../src/composables/usePostList.ts'
import type { PostSummary } from '../src/api/types.ts'
import type { PageResult } from '../src/api/types.ts'
import type { PostListQuery } from '../src/api/posts.ts'

function post(id: number): PostSummary {
  return {
    id,
    author: { id: 7, nickname: '小明' },
    text: '动态 ' + id,
    media: [],
    tags: ['校园'],
    createdAt: '2026-11-17T10:00:00+08:00',
    updatedAt: '2026-11-17T10:00:00+08:00',
    rating: { average: null, count: 0 },
  }
}

function page(items: PostSummary[], total = items.length, pageNo = 1): PageResult<PostSummary> {
  return { items, page: pageNo, pageSize: 10, total }
}

function deferred<T>() {
  let resolve!: (value: T) => void
  let reject!: (reason?: unknown) => void
  const promise = new Promise<T>((res, rej) => {
    resolve = res
    reject = rej
  })
  return { promise, resolve, reject }
}

describe('usePostList 筛选与竞态', () => {
  it('快速连续切换条件时，先发出的旧响应不覆盖新结果', async () => {
    const slow = deferred<PageResult<PostSummary>>()
    const fast = deferred<PageResult<PostSummary>>()
    const source = {
      list: vi.fn((query: PostListQuery) =>
        query.tag === '旧标签' ? slow.promise : fast.promise,
      ),
    }
    const list = usePostList(10, source)

    const first = list.loadFirstPage({ tag: '旧标签' })
    const second = list.loadFirstPage({ tag: '新标签' })

    fast.resolve(page([post(2)]))
    await second
    slow.resolve(page([post(1)]))
    await first

    expect(list.items.value.map((item) => item.id)).toEqual([2])
    expect(list.status.value).toBe('ready')
    expect(list.query.value.tag).toBe('新标签')
  })

  it('触底分页沿用当前筛选条件，不会退化成全量列表', async () => {
    const source = {
      list: vi.fn(async (query: PostListQuery) =>
        query.page === 1 ? page([post(1), post(2)], 4, 1) : page([post(3), post(4)], 4, 2),
      ),
    }
    const list = usePostList(2, source)

    await list.loadFirstPage({ from: '2026-11-01', to: '2026-11-30', tag: '校园' })
    await list.loadNextPage()

    expect(source.list).toHaveBeenLastCalledWith({
      from: '2026-11-01',
      to: '2026-11-30',
      tag: '校园',
      page: 2,
      pageSize: 2,
    })
    expect(list.items.value.map((item) => item.id)).toEqual([1, 2, 3, 4])
  })

  it('下拉刷新保留当前筛选条件', async () => {
    const source = { list: vi.fn(async () => page([post(9)])) }
    const list = usePostList(10, source)

    await list.loadFirstPage({ tag: '校园' })
    await list.refresh()

    expect(source.list).toHaveBeenLastCalledWith({ tag: '校园', page: 1, pageSize: 10 })
  })
})
