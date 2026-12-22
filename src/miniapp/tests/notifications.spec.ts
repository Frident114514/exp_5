// @vitest-environment jsdom
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { installUniStub, type UniRequestOptions, type UniStub } from './helpers/uni-stub'
import { authStore } from '../src/stores/auth'
import {
  notificationUnreadCount, pendingFriendRequestCount, refreshNotificationBadges,
} from '../src/stores/notificationBadge'
import Notifications from '../src/pages/notifications/index.vue'
import Registrations from '../src/pages/my-registrations/index.vue'
import FriendHub from '../src/pages/friend-hub/index.vue'

const query = vi.hoisted(() => ({} as Record<string, string>))
vi.mock('@dcloudio/uni-app', () => ({
  onLoad: (fn: (params: typeof query) => void) => fn(query),
  onShow: (fn: () => void) => fn(),
  onPullDownRefresh: () => {},
  onReachBottom: () => {},
}))

let stub: UniStub
const setBadge = vi.fn()
const removeBadge = vi.fn()
const user = { id: 7, role: 'USER' as const, nickname: '同学', account: 'student' }
const page = (items: unknown[], total = items.length) => ({ items, total, page: 1, pageSize: 10 })
const path = (request: UniRequestOptions) => request.url.split('/api/v1')[1]
const ok = (request: UniRequestOptions, data: unknown) =>
  request.success?.({ statusCode: 200, data: { code: 'OK', data, message: '' } })
const appointment = {
  id: 23, authorId: 7, postId: 81, kind: 'HELP_WANTED', visibilityStatus: 'PUBLIC',
  postText: '周六羽毛球', capacity: 4, approvedCount: 0, pendingCount: 1, remainingCount: 4,
}
const registration = { id: 13, applicantId: 8, status: 'PENDING' }

beforeEach(async () => {
  stub = installUniStub()
  Object.assign(uni, { setTabBarBadge: setBadge, removeTabBarBadge: removeBadge })
  for (const key of Object.keys(query)) delete query[key]
  authStore.clear()
  await refreshNotificationBadges()
  vi.clearAllMocks()
  authStore.setSession({ accessToken: 'test-session', expiresAt: '', user })
})

describe('消息通知与好友申请', () => {
  it('两个入口分开计数，申请按 total 展示，退出后旧响应不能恢复角标', async () => {
    stub.respond(req => ok(req, path(req) === '/notifications/unread-count' ? 3 : page([], 123)))
    await refreshNotificationBadges()
    expect(setBadge).toHaveBeenCalledWith(expect.objectContaining({ index: 1, text: '99+' }))
    expect(setBadge).toHaveBeenCalledWith(expect.objectContaining({ index: 4, text: '3' }))
    const late: UniRequestOptions[] = []
    stub.respond(req => late.push(req))
    const refresh = refreshNotificationBadges()
    await flushPromises()
    authStore.clear()
    await refreshNotificationBadges()
    late.forEach(req => ok(req, path(req).includes('friend-requests') ? page([], 1) : 2))
    await refresh
    expect(pendingFriendRequestCount.value).toBe(0)
    expect(notificationUnreadCount.value).toBe(0)
  })

  it('接受好友后，申请标签和底部好友角标同时清空', async () => {
    stub.respond(req => ok(req, path(req).startsWith('/friend-requests?')
      ? page([{ id: 55, requester: user, status: 'PENDING' }]) : path(req) === '/notifications/unread-count' ? 0 : page([])))
    const wrapper = mount(FriendHub)
    await flushPromises()
    await wrapper.findAll('.tabs__item')[1].trigger('tap')
    await flushPromises()
    expect(wrapper.get('.tabs__badge').text()).toBe('1')
    await wrapper.get('.pill--ok').trigger('tap')
    await flushPromises()
    expect(wrapper.find('.tabs__badge').exists()).toBe(false)
    expect(removeBadge).toHaveBeenLastCalledWith(expect.objectContaining({ index: 1 }))
  })

  it('加载不清未读，点击只读一条并打开原帖，全部已读由用户主动触发', async () => {
    let count = 2
    const notice = { id: 4, type: 'POST_LIKE', postId: 81, postText: '周六羽毛球', readAt: null }
    stub.respond(req => {
      const url = path(req)
      if (url.includes('/friend-requests?')) return ok(req, page([]))
      if (url === '/notifications/unread-count') return ok(req, count)
      if (url === '/notifications/4/read' || url === '/notifications/read-all') {
        count--
        return ok(req, 1)
      }
      ok(req, page([notice, { ...notice, id: 5, type: 'POST_COMMENT' }]))
    })
    const wrapper = mount(Notifications)
    await flushPromises()
    expect(wrapper.findAll('.notice__dot')).toHaveLength(2)
    expect(stub.calls.requests.every(r => r.method === 'GET')).toBe(true)
    await wrapper.get('.notice').trigger('tap')
    await flushPromises()
    expect(wrapper.findAll('.notice__dot')).toHaveLength(1)
    expect(stub.calls.navigations[0].url).toBe('/pages/detail/index?postId=81')
    await wrapper.get('.toolbar button').trigger('tap')
    await flushPromises()
    expect(wrapper.findAll('.notice__dot')).toHaveLength(0)
    expect(stub.calls.requests.filter(req => req.method === 'PUT').map(path))
      .toEqual(['/notifications/4/read', '/notifications/read-all'])
  })
})

describe('我的预约与报名', () => {
  it('从报名通知打开较早的招募，展示全部申请记录并保留原帖入口', async () => {
    stub.respond(req => {
      const url = path(req)
      if (url.startsWith('/notifications?')) return ok(req, page([{
        id: 6, type: 'REGISTRATION_SUBMITTED', appointmentId: 23, postText: '周六羽毛球', readAt: '2026-12-22',
      }]))
      if (url === '/appointments/23') return ok(req, appointment)
      if (url.startsWith('/appointments/23/registrations?')) return ok(req, page([registration, { ...registration, id: 18, status: 'APPROVED' }]))
      if (url === '/users/8/profile') return ok(req, user)
      return ok(req, url === '/notifications/unread-count' ? 0 : page([]))
    })
    const inbox = mount(Notifications)
    await flushPromises()
    await inbox.get('.notice').trigger('tap')
    expect(stub.calls.navigations[0].url).toBe('/pages/my-registrations/index?appointmentId=23')
    query.appointmentId = '23'
    const wrapper = mount(Registrations)
    await flushPromises()
    expect(wrapper.text()).toContain('周六羽毛球')
    expect(wrapper.findAll('.reg')).toHaveLength(2)
    expect(wrapper.findAll('.reg__actions')).toHaveLength(1)
    expect(stub.calls.requests.map(path)).toContain('/appointments/23/registrations?page=1&pageSize=10')
    await wrapper.get('.card__button button').trigger('tap')
    expect(stub.calls.navigations.at(-1)?.url).toBe('/pages/detail/index?postId=81')
  })

  it('切换到参与记录可见审核进度，原帖不可见时无详情跳转', async () => {
    stub.respond(req => ok(req, path(req).startsWith('/appointments/registrations/me?')
      ? page([{ appointment: null, registration, postText: null },
        { appointment, registration: { id: 14, status: 'APPROVED' }, postText: '周六羽毛球' }])
      : page([])))
    const wrapper = mount(Registrations)
    await flushPromises()
    await wrapper.findAll('.tabs__item')[1].trigger('tap')
    await flushPromises()
    const cards = wrapper.findAll('.card--participation')
    expect(cards[0].text()).toContain('待审核')
    expect(cards[0].text()).toContain('原动态已不可见')
    await cards[0].trigger('tap')
    expect(stub.calls.navigations).toHaveLength(0)
    expect(cards[1].text()).toContain('已通过')
    await cards[1].trigger('tap')
    expect(stub.calls.navigations[0].url).toBe('/pages/detail/index?postId=81')
    expect(wrapper.find('.reg__actions').exists()).toBe(false)
  })
})
