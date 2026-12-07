import { countCodePoints } from './postRules'

export const MAX_TAGS = 5
export const MAX_TAG_LENGTH = 20

export interface TagValidationResult {
  tags: string[]
  error: string
}

/** 标签按契约区分大小写；仅去除首尾空白、空项和重复项。 */
export function normalizeTagValues(values: string[] | null | undefined): string[] {
  const result: string[] = []
  for (const raw of Array.isArray(values) ? values : []) {
    const name = String(raw ?? '').trim()
    if (!name || result.includes(name)) continue
    result.push(name)
    if (result.length >= MAX_TAGS) break
  }
  return result
}

export function validateTags(values: string[] | null | undefined): TagValidationResult {
  const tags = normalizeTagValues(values)
  for (const tag of tags) {
    const length = countCodePoints(tag)
    if (length < 1 || length > MAX_TAG_LENGTH) {
      return { tags, error: `标签“${tag}”长度须为 1–${MAX_TAG_LENGTH} 个字符` }
    }
  }
  const rawCount = (Array.isArray(values) ? values : []).filter((value) => String(value ?? '').trim()).length
  if (rawCount > MAX_TAGS) {
    return { tags, error: `最多添加 ${MAX_TAGS} 个标签` }
  }
  return { tags, error: '' }
}

export interface AddTagResult extends TagValidationResult {
  duplicate: boolean
}

export function addTag(current: string[], raw: string): AddTagResult {
  const name = raw.trim()
  if (!name) return { tags: [...current], error: '', duplicate: false }
  if (current.includes(name)) return { tags: [...current], error: '该标签已存在', duplicate: true }
  if (current.length >= MAX_TAGS) return { tags: [...current], error: `最多添加 ${MAX_TAGS} 个标签`, duplicate: false }
  if (countCodePoints(name) > MAX_TAG_LENGTH) {
    return { tags: [...current], error: `单个标签最多 ${MAX_TAG_LENGTH} 个字符`, duplicate: false }
  }
  return { tags: [...current, name], error: '', duplicate: false }
}

export function mergeSuggestedTags(current: string[], suggested: string[]): string[] {
  return normalizeTagValues([...current, ...suggested])
}