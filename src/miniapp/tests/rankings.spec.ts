// @vitest-environment jsdom
import { describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { onLoad } from '@dcloudio/uni-app'
import { getCampusRank, getWeeklyPostRank, listCampusEntities, type CampusRankItem } from '../src/api/campus'
import { postsApi } from '../src/api/posts'
import type { PageResult } from '../src/api/types'
import Rankings from '../src/pages/rankings/index.vue'
import { installUniStub } from './helpers/uni-stub'

vi.mock('@dcloudio/uni-app', () => ({ onLoad: vi.fn(), onShow: vi.fn() }))
vi.mock('../src/api/campus', () => ({ getCampusRank: vi.fn(), getWeeklyPostRank: vi.fn(), listCampusEntities: vi.fn() }))
vi.mock('../src/api/posts', () => ({ postsApi: { list: vi.fn() } }))

function page(item: CampusRankItem): PageResult<CampusRankItem> {
  return { items: [item], page: 1, pageSize: 20, total: 1 }
}

const score = { rank: 1, contributionAverage: 4, ratingAverage: 4, ratingCount: 5, participantCount: 5, rankChange: null }

function mountRankings() {
  return mount(Rankings, { global: { stubs: { CampusCover: { template: '<div><slot /></div>' } } } })
}

describe('校园榜单', () => {
  it('热帖缺少摘要也能通过 postId 打开动态详情', async () => {
    const stub = installUniStub()
    vi.mocked(getWeeklyPostRank).mockResolvedValueOnce({
      weekStart: '2026-12-14', weekEnd: '2026-12-21', items: [{ postId: 17, rank: 1, score: 9 }],
    })
    vi.mocked(postsApi.list).mockRejectedValueOnce(new Error('网络错误'))
    vi.mocked(onLoad).mockImplementationOnce(callback => callback({}))
    const wrapper = mountRankings()
    await flushPromises()
    await wrapper.get('.rank-row').trigger('tap')
    expect(stub.calls.navigations.at(-1)).toEqual({ type: 'navigateTo', url: '/pages/detail/index?postId=17' })
    wrapper.unmount()
  })

  it('菜品请求晚于老师榜返回，仍显示最后选择的老师榜', async () => {
    let finishDish!: (result: PageResult<CampusRankItem>) => void
    const late = new Promise<PageResult<CampusRankItem>>(resolve => { finishDish = resolve })
    vi.mocked(getCampusRank).mockReturnValueOnce(late).mockResolvedValueOnce(page({
      ...score, entity: { id: 2, status: 'APPROVED', type: 'TEACHER', name: '陈老师' },
    }))
    vi.mocked(listCampusEntities).mockResolvedValue({ items: [], page: 1, pageSize: 50, total: 0 })
    const wrapper = mountRankings()
    const tabs = wrapper.findAll('.tab')
    await tabs[1].trigger('tap')
    await tabs[2].trigger('tap')
    await flushPromises()
    expect(wrapper.get('.row__title').text()).toBe('陈老师')
    finishDish(page({ ...score, entity: { id: 1, status: 'APPROVED', type: 'DISH', name: '番茄面' } }))
    await flushPromises()
    expect(wrapper.get('.row__title').text()).toBe('陈老师')
    wrapper.unmount()
  })

  it('正式榜与目录独立翻页，过滤已入榜条目，后续页失败可原页重试', async () => {
    const first = { id: 1, status: 'APPROVED', type: 'DISH', name: '番茄面' } as const
    const second = { ...first, id: 2, name: '牛肉面' }
    vi.mocked(getCampusRank)
      .mockResolvedValueOnce({ ...page({ ...score, entity: first }), total: 21 })
      .mockRejectedValueOnce(new Error('网络错误'))
      .mockResolvedValueOnce({ ...page({ ...score, rank: 21, entity: second }), page: 2, total: 21 })
    vi.mocked(listCampusEntities)
      .mockResolvedValueOnce({ items: [first], page: 1, pageSize: 50, total: 51 })
      .mockResolvedValueOnce({ items: [{ ...first, id: 3, name: '拌面', ratingCount: 2 }], page: 2, pageSize: 50, total: 51 })
    const wrapper = mountRankings()
    await wrapper.findAll('.tab')[1].trigger('tap')
    await flushPromises()
    expect(wrapper.find('.below').exists()).toBe(false)
    await wrapper.findAll('.more')[0].trigger('tap')
    await flushPromises()
    expect(wrapper.get('.row__title').text()).toBe('番茄面')
    expect(wrapper.get('.more').text()).toContain('重试')
    await wrapper.get('.more').trigger('tap')
    await flushPromises()
    expect(getCampusRank).toHaveBeenLastCalledWith('DISH', 'RED', { page: 2, pageSize: 20 })
    expect(wrapper.findAll('.row__title').map(row => row.text())).toEqual(['番茄面', '牛肉面'])
    await wrapper.get('.more').trigger('tap')
    await flushPromises()
    expect(listCampusEntities).toHaveBeenLastCalledWith('DISH', { page: 2, pageSize: 50 })
    expect(wrapper.get('.below').text()).toContain('拌面')
    expect(wrapper.find('.more').exists()).toBe(false)
    wrapper.unmount()
  })

  it('目录失败不误报空榜，重试后从老师榜提交时保留登录回跳类型', async () => {
    const stub = installUniStub()
    vi.mocked(getCampusRank).mockResolvedValueOnce({ items: [], page: 1, pageSize: 20, total: 0 })
    vi.mocked(listCampusEntities)
      .mockRejectedValueOnce(new Error('网络错误'))
      .mockResolvedValueOnce({ items: [], page: 1, pageSize: 50, total: 0 })
    const wrapper = mountRankings()
    await wrapper.findAll('.tab')[2].trigger('tap')
    await flushPromises()
    expect(wrapper.text()).not.toContain('榜单暂无条目')
    await wrapper.get('.more').trigger('tap')
    await flushPromises()
    await wrapper.get('.state__action').trigger('tap')
    expect(decodeURIComponent(stub.calls.navigations.at(-1)?.url ?? '')).toContain('redirect=/pages/entity-submit/index?type=TEACHER')
    wrapper.unmount()
  })
})
