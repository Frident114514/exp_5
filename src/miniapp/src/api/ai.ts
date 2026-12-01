import { resolveAiSummaryPath, resolveAiTagsPath } from '../config/env.ts'
import { post } from './http.ts'
import { PostApiError } from './types.ts'

type PostFn = <T>(path: string, data?: unknown) => Promise<T>

export interface AiAssistApi {
  recommendTags(text: string): Promise<string[]>
  generateSummary(text: string): Promise<string>
}

function normalizeTagResponse(value: string[] | { tags?: string[]; suggestions?: string[] }): string[] {
  if (Array.isArray(value)) return value.filter((item): item is string => typeof item === 'string')
  const tags = value.tags ?? value.suggestions
  if (!Array.isArray(tags)) throw new PostApiError('DEPENDENCY_UNAVAILABLE', '模型服务未返回可用的标签')
  return tags.filter((item): item is string => typeof item === 'string')
}

function normalizeSummaryResponse(value: { summary?: string; text?: string } | string): string {
  const summary = typeof value === 'string' ? value : value.summary ?? value.text ?? ''
  if (!summary.trim()) throw new PostApiError('DEPENDENCY_UNAVAILABLE', '模型服务未返回可用摘要')
  return summary.trim()
}

export function createAiAssistApi(postRequest: PostFn = post): AiAssistApi {
  return {
    async recommendTags(text: string): Promise<string[]> {
      const result = await postRequest<string[] | { tags?: string[]; suggestions?: string[] }>(resolveAiTagsPath(), { text })
      return normalizeTagResponse(result)
    },
    async generateSummary(text: string): Promise<string> {
      const result = await postRequest<{ summary?: string; text?: string } | string>(resolveAiSummaryPath(), { text })
      return normalizeSummaryResponse(result)
    },
  }
}

export const aiAssistApi = createAiAssistApi()