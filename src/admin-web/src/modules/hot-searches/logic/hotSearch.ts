import { onScopeDispose, ref, shallowRef, watch } from 'vue'
import type { Ref } from 'vue'

import { ApiError, getErrorMessage } from '../../../common/data/http'
import type { BlockedHotTerm, HotSearchResult } from '../../../common/data/models'

/** 上限与数据库中 reason 字段的长度一致，界面另要求至少填写 1 个字符。 */
export const BLOCK_REASON_LIMIT = 100

/*
行为：校验管理员填写的屏蔽原因。
实现：去除首尾空白后按 Unicode 码点计数，原因不能为空。
*/
export function validateBlockReason(input: string): string {
  const reason = input.trim()
  if (!reason || Array.from(reason).length > BLOCK_REASON_LIMIT) {
    throw new Error(`屏蔽原因须为 1 至 ${BLOCK_REASON_LIMIT} 个字符`)
  }
  return reason
}

/*
行为：同时读取公开热搜榜和管理员的已屏蔽词。
实现：两个请求各自记录结果和错误，任一失败不影响另一个展示，旧会话的响应被丢弃。
*/
export function useHotSearch(
  loadHot: (signal: AbortSignal) => Promise<HotSearchResult>,
  loadBlocked: (signal: AbortSignal) => Promise<BlockedHotTerm[]>,
  sessionVersion: Readonly<Ref<number>>,
) {
  const hot = shallowRef<HotSearchResult | null>(null)
  const blocked = shallowRef<BlockedHotTerm[] | null>(null)
  const loading = ref(false)
  const hotError = ref('')
  const blockedError = ref('')
  const forbidden = ref(false)
  let controller: InstanceType<typeof globalThis.AbortController> | null = null

  /*
  行为：判断一次读取是否仍然对应当前页面和会话。
  实现：请求已被取消或会话版本变化时，结果不再写入页面。
  */
  function isCurrent(request: InstanceType<typeof globalThis.AbortController>): boolean {
    return controller === request && !request.signal.aborted
  }

  /*
  行为：刷新热搜榜和已屏蔽词。
  实现：取消上一次读取后并行请求；权限被拒时清空数据并禁用操作。
  */
  async function reload(): Promise<void> {
    controller?.abort()
    const current = new globalThis.AbortController()
    controller = current
    const version = sessionVersion.value
    loading.value = true
    hotError.value = ''
    blockedError.value = ''
    const readHot = async () => {
      try {
        const result = await loadHot(current.signal)
        if (isCurrent(current)) hot.value = result
      } catch (failure) {
        if (isCurrent(current)) hotError.value = getErrorMessage(failure)
      }
    }
    const readBlocked = async () => {
      try {
        const result = await loadBlocked(current.signal)
        if (!isCurrent(current)) return
        blocked.value = result
        forbidden.value = false
      } catch (failure) {
        if (!isCurrent(current)) return
        blockedError.value = getErrorMessage(failure)
        forbidden.value =
          failure instanceof ApiError && (failure.status === 401 || failure.status === 403)
      }
    }
    await Promise.all([readHot(), readBlocked()])
    if (controller === current && version === sessionVersion.value) {
      loading.value = false
      controller = null
    }
  }

  /*
  行为：会话失效或离开页面时清空热搜数据。
  实现：取消在途请求，避免下一个登录的管理员看到上一位的数据。
  */
  function clear(): void {
    controller?.abort()
    controller = null
    hot.value = null
    blocked.value = null
    loading.value = false
    hotError.value = ''
    blockedError.value = ''
    forbidden.value = false
  }

  watch(sessionVersion, clear, { flush: 'sync' })
  onScopeDispose(clear)
  return { hot, blocked, loading, hotError, blockedError, forbidden, reload }
}
