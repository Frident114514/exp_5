/**
 * 媒体播放辅助（M07 第二周）
 *
 * 视频地址来自 `GET /media/{mediaId}/content`；契约未提供封面字段，
 * 因此播放器不伪造 poster，只在调用方显式传入时使用。
 */

/**
 * 重试时重建地址以绕过缓存/断流：
 * attempt 为 0 时原样返回，之后追加 `_retry=N`（不改变契约路径）。
 */
export function buildRetrySrc(src: string, attempt: number): string {
  const value = (src ?? '').trim()
  if (!value || attempt <= 0) return value
  const separator = value.includes('?') ? '&' : '?'
  return value + separator + '_retry=' + attempt
}
