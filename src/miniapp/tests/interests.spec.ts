// @vitest-environment jsdom
import { expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { onShow } from '@dcloudio/uni-app'
import { getFriendRecommendations, saveMyInterests } from '../src/api/interests'
import { postsApi } from '../src/api/posts'
import type { FriendRecommendationResult, PageResult, PostSummary } from '../src/api/types'
import Interests from '../src/pages/interests/index.vue'

vi.mock('@dcloudio/uni-app', () => ({ onShow: vi.fn() }))
vi.mock('../src/stores/auth', () => ({ authStore: { user: { id: 1 } } }))
vi.mock('../src/utils/navigate', () => ({ requireLogin: () => true }))
vi.mock('../src/utils/feedback', () => ({ toastSuccess: vi.fn(), toastError: vi.fn() }))
vi.mock('../src/api/posts', () => ({ postsApi: { list: vi.fn() } }))
vi.mock('../src/api/interests', () => ({
  getInterestCatalog: async () => ({ maxSelected: 12, items: [{ id: 8, name: '摄影', category: '艺术' }] }),
  getMyInterests: async () => ({ tagIds: [] }),
  getRecommendationSettings: async () => ({ receiveRecommendations: true, allowBeingRecommended: true }),
  saveMyInterests: vi.fn(),
  getFriendRecommendations: vi.fn(),
}))

it('首次保存立即展示其他人的推荐，旧请求晚到不能清空新结果', async () => {
  const users = [1, 2].map(id => ({ id, nickname: '用户' + id, role: 'USER' as const, account: 'u' + id }))
  const recs = { weekStart: '2026-12-21', generatedAt: null, items: users.map(user => ({
    user, tagSimilarity: 1, mutualFriendCount: 0, reasons: ['摄影'],
  })) }
  const feed = { page: 1, pageSize: 5, total: 2, items: users.map(author => ({
    id: author.id, author, text: '作品' + author.id, tags: [], media: [], rating: { average: null, count: 0 },
    createdAt: '', updatedAt: '',
  })) }
  let finishFriends!: (value: FriendRecommendationResult) => void
  let finishFeed!: (value: PageResult<PostSummary>) => void
  vi.mocked(getFriendRecommendations).mockReturnValueOnce(new Promise(resolve => { finishFriends = resolve }))
    .mockResolvedValueOnce(recs)
  vi.mocked(postsApi.list).mockReturnValueOnce(new Promise(resolve => { finishFeed = resolve }))
    .mockResolvedValueOnce(feed)
  vi.mocked(saveMyInterests).mockResolvedValueOnce({ tagIds: [8] })
  vi.mocked(onShow).mockImplementationOnce(callback => callback())
  const wrapper = mount(Interests, { global: { stubs: {
    AppHeader: true, Avatar: true, PostActionSheet: true,
    AppButton: { template: '<button @click="$emit(\'click\')">保存兴趣</button>', emits: ['click'] },
    FeedPostCard: { props: ['post'], template: '<div>{{post.text}}</div>' },
  } } })
  await flushPromises()
  await wrapper.get('.chip').trigger('tap')
  await wrapper.get('button').trigger('click')
  await flushPromises()
  expect(saveMyInterests).toHaveBeenCalledWith([8])
  expect(getFriendRecommendations).toHaveBeenCalledTimes(2)
  expect(postsApi.list).toHaveBeenCalledTimes(2)
  expect(wrapper.text()).toContain('用户2')
  expect(wrapper.text()).toContain('作品2')
  finishFriends({ ...recs, items: [] })
  finishFeed({ ...feed, items: [], total: 0 })
  await flushPromises()
  expect(wrapper.get('.rec__name').text()).toBe('用户2')
  expect(wrapper.get('.feed-list').text()).toBe('作品2')
  expect(wrapper.text()).not.toContain('用户1')
  wrapper.unmount()
})
