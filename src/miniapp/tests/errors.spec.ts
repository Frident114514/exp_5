import { describe, expect, it } from 'vitest'
import { ApiError, describeError, friendlyErrorMessage } from '../src/api/errors'

describe('用户可见错误文案', () => {
  it('保留正常的中文业务提示', () => {
    expect(friendlyErrorMessage('该申请已被处理', 409)).toBe('该申请已被处理')
    expect(describeError({ status: 404, code: 'NOT_FOUND', message: '动态不存在' })).toBe('动态不存在')
  })

  it('隐藏堆栈、SQL、模型字段或过长的原始响应', () => {
    expect(friendlyErrorMessage('SQL syntax error near select', 500)).not.toContain('SQL')
    expect(friendlyErrorMessage('engineMode=LLM fallbackReason=timeout')).not.toContain('engineMode')
    expect(friendlyErrorMessage('第一行\n    at Object.<anonymous>')).not.toContain('Object')
  })

  it('服务端 5xx 一律使用简短兜底文案', () => {
    const error = { status: 500, code: 'INTERNAL_ERROR', message: 'NullPointerException at service' }
    expect(describeError(error)).toBe('服务端暂时不可用，请稍后重试')
  })

  it('网络异常给出可行动提示', () => {
    const error = new ApiError('network', 'Network Error')
    expect(describeError(error)).toBe('网络连接失败，请检查网络后重试')
  })
})
