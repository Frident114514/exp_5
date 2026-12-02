import { onScopeDispose, ref, shallowRef, watch } from 'vue'
import type { Ref } from 'vue'

import { ApiError, getErrorMessage } from '../../../common/data/http'
import type { StatisticsQuery, StatisticsResult } from '../../../common/data/models'

/*
行为：查询统计并记录最近一次成功的范围。
实现：仅当前会话的最新请求可更新页面，权限拒绝时清除已有统计。
*/
export function useStatistics(
  load: (query: StatisticsQuery, signal: AbortSignal) => Promise<StatisticsResult>,
  version: Readonly<Ref<number>>,
) {
  const submitted = shallowRef<StatisticsQuery>({})
  const data = shallowRef<StatisticsResult | null>(null)
  const loading = ref(false)
  const error = ref('')
  const forbidden = ref(false)
  let controller: AbortController | null = null

  /*
  行为：按指定区间加载，未传入区间时重试已提交查询。
  实现：取消上次请求，通过信号忽略晚到的结果。
  */
  async function run(query: StatisticsQuery = submitted.value): Promise<void> {
    controller?.abort()
    const current = new AbortController()
    controller = current
    submitted.value = { ...query }
    loading.value = true
    error.value = ''
    forbidden.value = false
    try {
      const result = await load(query, current.signal)
      if (!current.signal.aborted) data.value = result
    } catch (failure) {
      if (current.signal.aborted) return
      error.value = getErrorMessage(failure)
      forbidden.value =
        failure instanceof ApiError && (failure.status === 401 || failure.status === 403)
      if (forbidden.value) data.value = null
    } finally {
      if (controller === current) {
        loading.value = false
        controller = null
      }
    }
  }

  /*
  行为：会话失效或离开页面时清理当前查询。
  实现：终止网络请求并清除数据及错误提示。
  */
  function clear(): void {
    controller?.abort()
    controller = null
    data.value = null
    loading.value = false
    error.value = ''
    forbidden.value = false
  }

  watch(version, clear, { flush: 'sync' })
  onScopeDispose(clear)
  return { data, loading, error, forbidden, run }
}
