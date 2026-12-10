import type { CampusEntityRow } from '../../../common/data/models'

export const REVIEW_REASON_LIMIT = 500

/*
行为：校验拒绝条目时填写的理由。
实现：去除首尾空白后按 Unicode 码点计数，与服务端的 1–500 字符规则一致。
*/
export function validateReviewReason(input: string): string {
  const reason = input.trim()
  if (!reason || Array.from(reason).length > REVIEW_REASON_LIMIT) {
    throw new Error(`拒绝理由须为 1 至 ${REVIEW_REASON_LIMIT} 个字符`)
  }
  return reason
}

/*
行为：生成条目的区分信息。
实现：菜品显示校区、饭堂和楼层，老师显示院系；为空的字段不显示。
*/
export function entityDetail(row: CampusEntityRow): string {
  return row.type === 'TEACHER'
    ? row.department || ''
    : [row.campus, row.cafeteria, row.floor].filter(Boolean).join(' · ')
}

/*
行为：判断条目图片能否作为缩略图显示。
实现：服务端只保存项目媒体的内容地址，这里核对格式后改用同一媒体的封面。
*/
export function entityCoverUrl(imageUrl: string | null): string | undefined {
  return imageUrl && /^\/api\/v1\/media\/[1-9]\d*\/content$/.test(imageUrl)
    ? imageUrl.replace(/\/content$/, '/cover')
    : undefined
}

/*
行为：为演示模式中有图片的菜品生成一张样例图。
实现：样例没有真实的媒体文件，用带菜名的本地图片代替，避免向不存在的媒体地址发请求。
*/
export function demoEntityImage(name: string): string {
  const safeName = name.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
  const svg =
    `<svg xmlns="http://www.w3.org/2000/svg" width="96" height="96">` +
    `<rect width="96" height="96" fill="#f0dcc0"/>` +
    `<circle cx="74" cy="22" r="24" fill="#d9b98c"/>` +
    `<rect x="0" y="62" width="96" height="34" fill="#e9cfa8"/>` +
    `<text x="8" y="84" font-size="11" fill="#5a4630" font-family="sans-serif">${safeName}</text>` +
    `</svg>`
  return `data:image/svg+xml;charset=utf-8,${encodeURIComponent(svg)}`
}
