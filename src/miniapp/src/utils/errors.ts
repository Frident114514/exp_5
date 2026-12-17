import { friendlyErrorMessage } from '../api/errors.ts'
import { PostApiError } from '../api/types'

export function getErrorMessage(error: unknown): string {
  if (error instanceof PostApiError) {
    return friendlyErrorMessage(error.message)
  }

  if (error instanceof Error && error.message.trim()) {
    return friendlyErrorMessage(error.message)
  }

  return '请求失败，请稍后重试'
}