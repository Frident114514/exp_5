import { countCodePoints, normalizePostText, POST_TEXT_MAX_LENGTH } from './postRules'
import { mediaIdsFrom, validateMediaComposition, type EditableMediaItem } from './media'
import { validateTags } from './tags'

export interface DraftValidation {
  valid: boolean
  message: string
  text: string
  mediaIds: number[]
  tags: string[]
}

export function validatePostDraft(
  rawText: string,
  media: EditableMediaItem[],
  rawTags: string[],
): DraftValidation {
  const text = normalizePostText(rawText)
  const mediaError = validateMediaComposition(media)
  if (mediaError) {
    return { valid: false, message: mediaError, text, mediaIds: [], tags: [] }
  }
  const tagResult = validateTags(rawTags)
  if (tagResult.error) {
    return { valid: false, message: tagResult.error, text, mediaIds: [], tags: [] }
  }
  const mediaIds = mediaIdsFrom(media)
  if (countCodePoints(text) > POST_TEXT_MAX_LENGTH) {
    return { valid: false, message: `正文最多 ${POST_TEXT_MAX_LENGTH} 个字符`, text, mediaIds, tags: tagResult.tags }
  }
  if (!text && mediaIds.length === 0) {
    return { valid: false, message: '文字和媒体至少填写一项', text, mediaIds, tags: tagResult.tags }
  }
  if (mediaIds.length !== media.length) {
    return { valid: false, message: '有媒体尚未上传完成', text, mediaIds, tags: tagResult.tags }
  }
  return { valid: true, message: '', text, mediaIds, tags: tagResult.tags }
}

/** AI 结果只对生成时的正文有效；正文变化后必须重新生成。 */
export function isSuggestionCurrent(sourceText: string, currentText: string): boolean {
  return normalizePostText(sourceText) === normalizePostText(currentText)
}

/** 用户确认后把摘要插入正文，不自动覆盖原文。 */
export function appendSummaryToText(currentText: string, summary: string): string {
  const current = currentText.trimEnd()
  const addition = summary.trim()
  if (!addition) return current
  if (!current) return addition
  if (current.includes(addition)) return current
  return `${current}\n\n摘要：${addition}`
}