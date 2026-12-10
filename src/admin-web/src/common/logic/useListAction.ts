import { computed, onScopeDispose, ref, shallowRef, watch } from 'vue'
import type { Ref } from 'vue'

import { ApiError, getErrorMessage } from '../data/http'

export interface ListActionTarget {
  id: number
  label: string
  excerpt?: string
}

type Recovery = 'saved' | 'uncertain' | 'missing'

export interface ListActionFeedback {
  type: 'success' | 'warning' | 'error' | 'info'
  message: string
  recovery?: Recovery
}

interface ListActionOptions {
  successMessage: string | (() => string)
  write: (id: number, signal: AbortSignal) => Promise<void>
  refresh: () => Promise<void>
  loading: Readonly<Ref<boolean>>
  listError: Readonly<Ref<string>>
  sessionVersion: Readonly<Ref<number>>
  keepOpenOnError?: (failure: ApiError) => boolean
  /** 写入已被服务端确认后调用，用于登记本次登录的管理操作。 */
  onSaved?: (target: ListActionTarget) => void
  /** 写入成功但部分目标未按预期处理时，把提示显示为警告。 */
  savedType?: () => ListActionFeedback['type']
}

/*
行为：确认并执行一项列表操作，提供只查询的恢复入口。
实现：每页只执行一个操作，通过取消信号和会话版本隔离失效响应。
*/
export function useListAction(options: ListActionOptions) {
  const target = shallowRef<ListActionTarget | null>(null)
  const submitting = ref(false)
  const feedback = shallowRef<ListActionFeedback | null>(null)
  const queryLocked = computed(
    () => target.value !== null || submitting.value || Boolean(feedback.value?.recovery),
  )
  const canAct = computed(
    () => !queryLocked.value && !options.loading.value && !options.listError.value,
  )
  let controller: AbortController | null = null

  /*
  行为：结束当前会话或页面上的管理交互。
  实现：关闭确认框并取消等待，旧响应不能改变页面或触发查询。
  */
  function reset(): void {
    controller?.abort()
    controller = null
    submitting.value = false
    target.value = null
    feedback.value = null
  }

  /*
  行为：打开指定记录的确认框。
  实现：仅允许操作当前有效列表，保存确认时显示的目标描述。
  */
  function open(nextTarget: ListActionTarget): void {
    if (!canAct.value) return
    feedback.value = null
    target.value = nextTarget
  }

  /*
  行为：取消尚未提交的确认。
  实现：只清除确认对象，正在提交时保持原状态。
  */
  function cancel(): void {
    if (!submitting.value) target.value = null
  }

  /*
  行为：判断这次操作能否更新页面。
  实现：匹配当前操作和会话，排除已退出页面或切换会话的响应。
  */
  function isCurrent(request: AbortController, version: number): boolean {
    return (
      controller === request && !request.signal.aborted && options.sessionVersion.value === version
    )
  }

  /*
  行为：重新读取记录并解除失效行的锁定。
  实现：只运行列表查询；查询失败时保留原来的恢复原因。
  */
  async function refreshList(
    request: AbortController,
    version: number,
    recovery: Recovery,
    type: ListActionFeedback['type'] = 'success',
  ): Promise<void> {
    await options.refresh()
    if (!isCurrent(request, version)) return
    if (options.listError.value) {
      if (recovery === 'saved') {
        feedback.value = { type: 'warning', message: '操作成功，列表更新失败', recovery }
      }
      return
    }
    feedback.value =
      recovery === 'saved'
        ? {
            type,
            message:
              typeof options.successMessage === 'string'
                ? options.successMessage
                : options.successMessage(),
          }
        : { type: 'info', message: '列表已刷新，请核对目标状态' }
  }

  /*
  行为：提交一次确认，成功后刷新列表。
  实现：先锁定按钮；响应无法确认时提示刷新核对，明确拒绝时显示接口原因。
  */
  async function confirm(): Promise<void> {
    const selected = target.value
    if (!selected || submitting.value || options.loading.value || options.listError.value) return
    const request = new AbortController()
    const version = options.sessionVersion.value
    controller = request
    feedback.value = null
    submitting.value = true
    try {
      try {
        await options.write(selected.id, request.signal)
      } catch (failure) {
        if (!isCurrent(request, version)) return
        if (
          failure instanceof ApiError &&
          failure.code !== 'INVALID_RESPONSE' &&
          options.keepOpenOnError?.(failure)
        ) {
          feedback.value = { type: 'error', message: getErrorMessage(failure) }
          return
        }
        target.value = null
        if (
          !(failure instanceof ApiError) ||
          failure.status < 400 ||
          failure.status >= 500 ||
          failure.code === 'INVALID_RESPONSE'
        ) {
          feedback.value = {
            type: 'warning',
            message: '操作结果未确认，请刷新列表核对',
            recovery: 'uncertain',
          }
        } else {
          feedback.value = {
            type: 'error',
            message: getErrorMessage(failure),
            recovery: failure.status === 404 ? 'missing' : undefined,
          }
        }
        return
      }
      if (!isCurrent(request, version)) return
      options.onSaved?.(selected)
      target.value = null
      await refreshList(request, version, 'saved', options.savedType?.() ?? 'success')
    } finally {
      if (isCurrent(request, version)) {
        submitting.value = false
        controller = null
      }
    }
  }

  /*
  行为：在管理操作反馈中重试列表读取。
  实现：沿用上一次写入的结果分类，不再发送管理写请求。
  */
  async function retryRefresh(): Promise<void> {
    const recovery = feedback.value?.recovery
    if (!recovery || submitting.value || options.loading.value) return
    const request = new AbortController()
    const version = options.sessionVersion.value
    controller = request
    submitting.value = true
    try {
      await refreshList(request, version, recovery)
    } finally {
      if (isCurrent(request, version)) {
        submitting.value = false
        controller = null
      }
    }
  }

  watch(options.sessionVersion, reset, { flush: 'sync' })
  onScopeDispose(reset)

  return { target, submitting, feedback, queryLocked, canAct, open, cancel, confirm, retryRefresh }
}
