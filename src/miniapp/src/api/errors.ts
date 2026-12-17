import { API_ERROR_CODES } from './types.ts'

/** 请求失败的分类，页面据此决定提示文案与是否展示“重试”。 */
export type ApiErrorKind = 'network' | 'timeout' | 'http' | 'business'

export interface ApiErrorInit {
  status?: number
  code?: string
}

/**
 * 统一的前端请求错误。
 * 不使用参数属性写法，保持可被 Node 直接运行（类型擦除）与 Vue 构建共用。
 */
export class ApiError extends Error {
  readonly kind: ApiErrorKind
  readonly status: number
  readonly code: string

  constructor(kind: ApiErrorKind, message: string, init: ApiErrorInit = {}) {
    super(message)
    this.name = 'ApiError'
    this.kind = kind
    this.status = init.status ?? 0
    this.code = init.code ?? ''
  }
}

export function isApiError(error: unknown): error is ApiError {
  if (error instanceof ApiError) {
    return true
  }
  // api/http.ts 的错误是普通对象（{status, code, message}），不经过本文件的类；
  // 这里做鸭子类型判定，保证两套请求层共用同一套错误文案与 404 判定。
  if (!error || typeof error !== 'object') {
    return false
  }
  const record = error as { status?: unknown; code?: unknown; message?: unknown }
  return (
    typeof record.status === 'number' &&
    typeof record.code === 'string' &&
    typeof record.message === 'string'
  )
}

/** 动态不存在或已删除（逻辑删除后详情返回 404）。 */
export function isNotFound(error: unknown): boolean {
  return isApiError(error) && (error.status === 404 || error.code === API_ERROR_CODES.NOT_FOUND)
}

const STATUS_MESSAGE: Record<number, string> = {
  400: '请求参数有误，请稍后重试',
  401: '登录状态已失效，请重新登录',
  403: '没有权限查看该内容',
  404: '内容不存在或已被删除',
  409: '操作冲突，请刷新后重试',
  413: '文件过大，超出上传限制',
  415: '不支持的文件格式',
}

export function httpStatusMessage(status: number): string {
  if (STATUS_MESSAGE[status]) return STATUS_MESSAGE[status]
  if (status >= 500) return '服务端暂时不可用，请稍后重试'
  return '请求失败，请稍后重试'
}

/** 可能是内部过程、技术字段、堆栈或原始响应的片段，不能直接展示给用户。 */
const UNSAFE_MESSAGE_PATTERN =
  /exception|stack\s*trace|sql|engineMode|fallbackReason|prompt|tokenVersion|undefined|null|\[object|<!doctype|<html|接口|模型|检索|候选|分数|堆栈|数据库|内部错误|提示词|降级|步骤|请求参数|响应体|异常|error:/i

/** 只把短小、正常的中文业务提示交给页面；内部错误统一换成状态码兜底文案。 */
export function friendlyErrorMessage(raw: unknown, status = 0): string {
  const original = typeof raw === 'string' ? raw : ''
  const text = original.replace(/\s+/g, ' ').trim()
  if (
    !text ||
    text.length > 80 ||
    /[\r\n]/.test(original) ||
    UNSAFE_MESSAGE_PATTERN.test(text) ||
    (!/[\u4e00-\u9fff]/.test(text) && /[A-Za-z]/.test(text))
  ) {
    return status > 0 ? httpStatusMessage(status) : '加载失败，请稍后重试'
  }
  return text
}

/** 把任意异常转成可展示的提示文案。 */
export function describeError(error: unknown): string {
  if (isApiError(error)) {
    if (error.kind === 'network') return '网络连接失败，请检查网络后重试'
    if (error.kind === 'timeout') return '请求超时，请检查网络后重试'
    if (error.status >= 500) return httpStatusMessage(error.status)
    return friendlyErrorMessage(error.message, error.status)
  }
  if (error instanceof Error && error.message) return friendlyErrorMessage(error.message)
  return '加载失败，请稍后重试'
}
