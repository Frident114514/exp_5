import { effectScope, ref } from 'vue'
import { describe, expect, it, vi } from 'vitest'

import { ApiError } from '../src/common/data/http'
import { useListAction } from '../src/common/logic/useListAction'

const selected = { id: 17, label: '测试动态' }

/*
行为：在独立响应式作用域里运行列表操作。
实现：用可控写请求、列表查询和会话版本覆盖重试与晚到响应。
*/
function setup() {
  const scope = effectScope()
  const sessionVersion = ref(1)
  const listError = ref('')
  const loading = ref(false)
  const write = vi.fn<(id: number, signal: AbortSignal) => Promise<void>>().mockResolvedValue()
  const refresh = vi.fn<() => Promise<void>>().mockResolvedValue()
  const action = scope.run(() =>
    useListAction({
      successMessage: '动态已删除',
      write,
      refresh,
      loading,
      listError,
      sessionVersion,
    }),
  )!
  return { scope, action, sessionVersion, loading, listError, write, refresh }
}

describe('列表管理操作', () => {
  it('取消不写入，快速重复确认只写一次', async () => {
    const { scope, action, write, refresh } = setup()
    action.open(selected)
    action.cancel()
    await action.confirm()
    expect(write).not.toHaveBeenCalled()
    action.open(selected)
    await Promise.all([action.confirm(), action.confirm()])
    expect(write).toHaveBeenCalledExactlyOnceWith(selected.id, expect.any(AbortSignal))
    expect(refresh).toHaveBeenCalledTimes(1)
    expect(action.feedback.value?.message).toBe('动态已删除')
    scope.stop()
  })

  it.each(['列表开始加载', '列表查询失败'])('%s后即使已打开确认框也不写入', async (reason) => {
    const { scope, action, loading, listError, write, refresh } = setup()
    action.open(selected)
    expect(action.target.value).toBe(selected)
    if (reason === '列表开始加载') loading.value = true
    else listError.value = '查询失败'

    await action.confirm()

    expect(write).not.toHaveBeenCalled()
    expect(refresh).not.toHaveBeenCalled()
    expect(action.target.value).toBe(selected)
    scope.stop()
  })

  it('已写成功但刷新失败时锁定旧行，恢复只查列表', async () => {
    const { scope, action, listError, write, refresh } = setup()
    refresh.mockImplementationOnce(async () => {
      listError.value = '网络失败'
    })
    action.open(selected)
    await action.confirm()
    expect(action.feedback.value?.message).toBe('操作成功，列表更新失败')
    expect(action.canAct.value).toBe(false)
    action.open(selected)
    await action.confirm()
    refresh.mockImplementationOnce(async () => {
      listError.value = ''
    })
    await action.retryRefresh()
    expect(write).toHaveBeenCalledTimes(1)
    expect(refresh).toHaveBeenCalledTimes(2)
    expect(action.canAct.value).toBe(true)
    expect(action.feedback.value?.message).toBe('动态已删除')
    scope.stop()
  })

  it('写入响应丢失时不自动重发，刷新也不宣称操作成功', async () => {
    const { scope, action, write, refresh } = setup()
    write.mockRejectedValueOnce(new ApiError('网络中断'))
    action.open(selected)
    await action.confirm()
    expect(action.feedback.value?.message).toContain('结果未确认')
    expect(action.canAct.value).toBe(false)
    expect(refresh).not.toHaveBeenCalled()
    await action.retryRefresh()
    expect(write).toHaveBeenCalledTimes(1)
    expect(refresh).toHaveBeenCalledTimes(1)
    expect(action.feedback.value?.message).toContain('请核对目标状态')
    scope.stop()
  })

  it.each(['切换会话', '离开页面'])('%s后忽略写入的迟到响应', async (reason) => {
    const { scope, action, sessionVersion, write, refresh } = setup()
    let finish = () => {}
    write.mockImplementationOnce(() => new Promise<void>((resolve) => (finish = resolve)))
    action.open(selected)
    const pending = action.confirm()
    if (reason === '切换会话') sessionVersion.value += 1
    else scope.stop()
    finish()
    await pending
    expect(write.mock.calls[0]?.[1].aborted).toBe(true)
    expect(refresh).not.toHaveBeenCalled()
    expect(action.feedback.value).toBeNull()
    scope.stop()
  })
})
