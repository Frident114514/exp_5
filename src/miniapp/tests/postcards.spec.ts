import { beforeEach, describe, expect, it, vi } from 'vitest'
import { installUniStub, type UniStub } from './helpers/uni-stub'
import { authStore, resetAuthStoreForTest } from '../src/stores/auth'
import { remind } from '../src/api/postcards'

let stub: UniStub
const card = { id: 12, title: '校园一周', weekStartDate: '2026-12-07', read: false }

function login(id: number) {
  authStore.setSession({
    user: { id, account: 'demo', nickname: '示例', role: 'USER' },
    accessToken: 'test-' + id, expiresAt: '',
  })
}

beforeEach(() => {
  stub = installUniStub()
  resetAuthStoreForTest()
  stub.respond(req => {
    const data = req.url.endsWith('/read') ? { read: true } : { hasNew: true, postcard: card }
    req.success?.({ statusCode: 200, data: { code: 'OK', data } })
  })
})

describe('记忆明信片', () => {
  it('游客不请求，同一用户同周只提醒一次，账号之间独立', async () => {
    await remind()
    expect(stub.calls.requests).toHaveLength(0)
    login(91)
    await Promise.all([remind(), remind()])
    await remind()
    expect(stub.calls.navigations.map(n => n.url)).toEqual(['/pages/postcards/index?id=12'])
    login(92)
    await remind()
    expect(stub.calls.navigations).toHaveLength(2)
  })

  it('稍后再看提交已读，不自动跳转', async () => {
    login(93)
    type Modal = { showModal(options: { success(result: { confirm: boolean, cancel: boolean }): void }): void }
    const modal = vi.spyOn(uni as unknown as Modal, 'showModal').mockImplementation(options => {
      options.success({ confirm: false, cancel: true })
    })
    await remind()
    await remind()
    expect(modal).toHaveBeenCalledTimes(1)
    expect(stub.calls.navigations).toHaveLength(0)
    expect(stub.calls.requests[1].url).toMatch(/postcards\/12\/read$/)
    modal.mockRestore()
  })

  it('没有新卡时不弹窗', async () => {
    login(94)
    stub.respond(req => req.success?.({ statusCode: 200, data: { code: 'OK', data: { hasNew: false, postcard: null } } }))
    await remind()
    expect(stub.calls.navigations).toHaveLength(0)
  })
})
