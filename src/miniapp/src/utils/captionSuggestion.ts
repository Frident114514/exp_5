import type { PostSuggestionResult } from '../api/types.ts'

/** 只根据已知的原因给出操作提示，不展示网关原始响应。 */
export function captionNotice(result: PostSuggestionResult, draft: string): string {
  if (result.engineMode === 'FALLBACK_KEYWORD') {
    const reason = result.fallbackReason ?? ''
    if (/额度/.test(reason)) return '今日智能文案额度已用完，已保留原文，明天可再试。'
    if (/超时|耗时过长/.test(reason)) return '生成超时，已保留原文。可稍后重试，或减少素材后再试。'
    if (/未配置|已关闭/.test(reason)) return '智能文案服务未启用，已保留原文，请联系管理员。'
    return '暂时无法生成文案，已保留原文，请稍后重试。'
  }
  const candidate = result.suggestedText?.trim()
  if (!candidate || candidate !== draft.trim()) return ''
  return result.engineMode === 'LLM' && !result.fallbackReason
    ? '你的文案已经写得不错，可以直接用。'
    : '已保留原文。'
}
