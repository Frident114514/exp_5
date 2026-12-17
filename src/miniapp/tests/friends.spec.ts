import { beforeEach, describe, expect, it } from 'vitest'
import { installUniStub, type UniStub } from './helpers/uni-stub'
import { resetUnauthorizedThrottle } from '../src/api/http'
import {
  FRIEND_ENDPOINTS,
  getAuthorRelationship,
  handleFriendRequest,
  listFriendRequests,
  listFriends,
  removeFriend,
  requireUserId,
  searchUsers,
  sendFriendRequest,
} from '../src/api/friends'
import { authStore, resetAuthStoreForTest } from '../src/stores/auth'

/**
 * 好友接口层：路径、方法、查询参数与请求体必须与
 * specs/contracts/m01-social-statistics.md「好友接口」一致。
 */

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

const page = { items: [], page: 1, pageSize: 10, total: 0 }

describe('searchUsers', () => {
  it('按契约拼接 keyword 与分页参数，并去掉首尾空白', async () => {
    respondOk(page)
    await searchUsers('  校园  ', { page: 2, pageSize: 20 })

    const request = stub.calls.requests[0]
    expect(request.method).toBe('GET')
    expect(request.url).toBe(
      'http://127.0.0.1:8080/api/v1/users/search?keyword=%E6%A0%A1%E5%9B%AD&page=2&pageSize=20'
    )
  })

  it('空关键词直接报错，不发请求', () => {
    expect(() => searchUsers('   ')).toThrow('搜索关键词不能为空')
    expect(stub.calls.requests).toHaveLength(0)
  })

  it('超过 64 字符的 keyword 直接报错', () => {
    expect(() => searchUsers('a'.repeat(65))).toThrow('搜索关键词最多 64 个字符')
  })
})

describe('sendFriendRequest', () => {
  it('POST /friend-requests，请求体为 { userId }', async () => {
    respondOk({ id: 9, status: 'PENDING' })
    await sendFriendRequest(7)

    const request = stub.calls.requests[0]
    expect(request.method).toBe('POST')
    expect(request.url).toBe('http://127.0.0.1:8080/api/v1/friend-requests')
    expect(request.data).toEqual({ userId: 7 })
  })

  it('用户 ID 非正整数时不发请求', () => {
    expect(() => sendFriendRequest(0)).toThrow('用户 ID 必须是正整数')
  })
})

describe('listFriendRequests', () => {
  it('默认查收到的待处理申请', async () => {
    respondOk(page)
    await listFriendRequests()

    expect(stub.calls.requests[0].url).toBe(
      'http://127.0.0.1:8080/api/v1/friend-requests?direction=incoming'
    )
  })

  it('可查发出的申请并带分页', async () => {
    respondOk(page)
    await listFriendRequests('outgoing', { page: 1, pageSize: 5 })

    expect(stub.calls.requests[0].url).toBe(
      'http://127.0.0.1:8080/api/v1/friend-requests?direction=outgoing&page=1&pageSize=5'
    )
  })
})

describe('handleFriendRequest', () => {
  it('PUT /friend-requests/{id}，body 为 { action }', async () => {
    respondOk({ id: 9, status: 'ACCEPTED' })
    await handleFriendRequest(9, 'ACCEPT')

    const request = stub.calls.requests[0]
    expect(request.method).toBe('PUT')
    expect(request.url).toBe('http://127.0.0.1:8080/api/v1/friend-requests/9')
    expect(request.data).toEqual({ action: 'ACCEPT' })
  })

  it('409（已处理/已取消）原样抛给页面，由页面提示并刷新', async () => {
    stub.respond((request) => {
      request.success?.({
        statusCode: 409,
        data: { code: 'CONFLICT', data: null, message: '该申请已被处理' },
      })
    })

    await expect(handleFriendRequest(9, 'REJECT')).rejects.toMatchObject({
      status: 409,
      code: 'CONFLICT',
      message: '该申请已被处理',
    })
  })
})

describe('listFriends / removeFriend', () => {
  it('GET /friends 带分页', async () => {
    respondOk(page)
    await listFriends({ page: 1, pageSize: 10 })

    expect(stub.calls.requests[0].url).toBe('http://127.0.0.1:8080/api/v1/friends?page=1&pageSize=10')
  })

  it('DELETE /friends/{userId}，重复解除也按成功处理', async () => {
    respondOk(null)
    await removeFriend(7)

    const request = stub.calls.requests[0]
    expect(request.method).toBe('DELETE')
    expect(request.url).toBe('http://127.0.0.1:8080/api/v1/friends/7')
  })

  it('管理员调用 403 时抛出可展示的错误', async () => {
    stub.respond((request) => {
      request.success?.({
        statusCode: 403,
        data: { code: 'FORBIDDEN', data: null, message: '管理员不能使用好友功能' },
      })
    })

    await expect(listFriends()).rejects.toMatchObject({ status: 403, code: 'FORBIDDEN' })
  })
})

describe('getAuthorRelationship', () => {
  function loginAs(id: number): void {
    authStore.setSession({
      accessToken: 'token',
      expiresAt: '2099-01-01T00:00:00Z',
      user: { id, account: 'tester', nickname: '测试', role: 'USER' },
    })
  }

  it('本人主页返回 SELF，不发关系请求', async () => {
    loginAs(7)
    await expect(getAuthorRelationship(7)).resolves.toEqual({
      relationship: 'SELF',
      requestId: null,
    })
    expect(stub.calls.requests).toHaveLength(0)
  })

  it('未登录只返回 NONE，不替用户发关系请求', async () => {
    await expect(getAuthorRelationship(7)).resolves.toEqual({
      relationship: 'NONE',
      requestId: null,
    })
    expect(stub.calls.requests).toHaveLength(0)
  })

  it('登录后读取权威关系接口，保留收到申请的 requestId', async () => {
    loginAs(9)
    respondOk({ userId: 7, relationship: 'PENDING_RECEIVED', requestId: 33 })

    await expect(getAuthorRelationship(7)).resolves.toEqual({
      relationship: 'PENDING_RECEIVED',
      requestId: 33,
    })
    expect(stub.calls.requests[0].url).toBe('http://127.0.0.1:8080/api/v1/users/7/relationship')
  })
})

describe('端点常量与 requireUserId', () => {
  it('端点与契约一致', () => {
    expect(FRIEND_ENDPOINTS.search).toBe('/users/search')
    expect(FRIEND_ENDPOINTS.requests).toBe('/friend-requests')
    expect(FRIEND_ENDPOINTS.request(5)).toBe('/friend-requests/5')
    expect(FRIEND_ENDPOINTS.friends).toBe('/friends')
    expect(FRIEND_ENDPOINTS.friend(7)).toBe('/friends/7')
  })

  it('非法 ID 直接报错', () => {
    expect(requireUserId(3)).toBe(3)
    expect(() => requireUserId(0)).toThrow('用户 ID 必须是正整数')
    expect(() => requireUserId(1.5)).toThrow('用户 ID 必须是正整数')
  })
})
