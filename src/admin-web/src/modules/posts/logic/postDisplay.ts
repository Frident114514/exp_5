import type { PostRow } from '../../../common/data/models'

export type PostContentType = 'text' | 'image' | 'video'

export const CONTENT_TYPE_LABELS: Record<PostContentType, string> = {
  text: '纯文字',
  image: '图片',
  video: '视频',
}

/*
行为：判断一条动态在列表中的内容类型。
实现：含视频即按视频展示，其次为图片，没有媒体时为纯文字。
*/
export function postContentType(post: Pick<PostRow, 'media'>): PostContentType {
  if (post.media.some((item) => item.type === 'VIDEO')) return 'video'
  return post.media.length ? 'image' : 'text'
}

/*
行为：限制列表缩略图只读取当前媒体的同源内容。
实现：列表地址须与媒体 ID 的约定路径完全一致，其他地址不交给浏览器请求。
*/
export function postMediaUrl(item: PostRow['media'][number]): string | undefined {
  const path = `/api/v1/media/${item.id}/content`
  return item.url === path ? path : undefined
}
