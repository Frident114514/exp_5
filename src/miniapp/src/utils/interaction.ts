/**
 * 评分与评论的纯逻辑（M07 第二周）
 *
 * 字段与限制来自 specs/contracts/interaction-module.md：
 *   - 评分 score 为 1–5 的 JSON 整数；
 *   - 评论去除首尾空白后按 Unicode 码点计算 1–500 字符，纯空白拒绝；
 *   - 作者不能给自己的动态评分/评论，管理员也不能参与（服务端 403，前端提前提示）。
 *
 * 敏感词错误码尚未进入契约：这里不判断具体 code，任何提交失败都由页面保留输入。
 */

export const COMMENT_MAX_LENGTH = 500

/** 按 Unicode 码点计数，emoji 不会被算成两个字符。 */
export function countCommentChars(text: string): number {
  return Array.from((text ?? '').trim()).length
}

export type CommentValidation =
  | { ok: true; value: string }
  | { ok: false; message: string }

/** 校验并返回去除首尾空白后的内容；失败时给出可直接展示的中文说明。 */
export function validateComment(text: string): CommentValidation {
  const value = (text ?? '').trim()
  if (!value) {
    return { ok: false, message: '评论不能为空' }
  }
  const length = Array.from(value).length
  if (length > COMMENT_MAX_LENGTH) {
    return { ok: false, message: '评论最多 ' + COMMENT_MAX_LENGTH + ' 字，当前 ' + length + ' 字' }
  }
  return { ok: true, value }
}

/** 评分必须是 1–5 的整数；非法值返回 null，由页面提示。 */
export function clampScore(score: number): number | null {
  if (!Number.isInteger(score) || score < 1 || score > 5) return null
  return score
}

export type InteractionBlockReason = 'login' | 'author' | 'admin' | ''

export interface InteractionUser {
  id: number
  role?: string
}

/**
 * 判断当前用户能否与这条动态互动。
 * 返回空串表示可以；否则给出阻止原因，页面据此显示登录引导或只读提示。
 */
export function checkInteraction(
  user: InteractionUser | null | undefined,
  authorId: number,
): InteractionBlockReason {
  if (!user) return 'login'
  if (user.role === 'ADMIN') return 'admin'
  if (user.id === authorId) return 'author'
  return ''
}

/** 阻止原因对应的提示文案；可互动时返回空串。 */
export function interactionHint(reason: InteractionBlockReason): string {
  if (reason === 'login') return '登录后可以评分和评论'
  if (reason === 'author') return '不能给自己的动态评分或评论'
  if (reason === 'admin') return '管理员账号不参与评分和评论'
  return ''
}
