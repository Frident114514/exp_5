import type { createAdminApi } from '../../../common/data/adminApi'
import { ApiError } from '../../../common/data/http'
import type { CampusEntityRow, CampusEntityType } from '../../../common/data/models'

type AdminApi = ReturnType<typeof createAdminApi>

// 在任何写入前取齐待审条目，避免逐页通过后剩余条目移到上一页。
export async function collectPending(
  list: AdminApi['listCampusEntities'],
  type: CampusEntityType | undefined,
  signal: AbortSignal,
) {
  const rows: CampusEntityRow[] = []
  const ids = new Set<number>()
  const pageSize = 50
  let total: number | undefined
  for (let page = 1; ; page++) {
    signal.throwIfAborted()
    const result = await list({ type, status: 'PENDING', page, pageSize }, signal)
    total ??= result.total
    const changed = '待审核列表已变化，请重新发起批量审核'
    if (result.total !== total || result.items.length !== Math.min(pageSize, total - rows.length))
      throw new Error(changed)
    for (const row of result.items) {
      if (row.status !== 'PENDING' || (type && row.type !== type) || ids.has(row.id))
        throw new Error(changed)
      ids.add(row.id)
      rows.push(row)
    }
    if (rows.length === total) return rows
  }
}

// 每条沿用管理员审核接口。权限失效或结果不确定时停止，不自动重发写请求。
export async function approveBatch(
  rows: readonly CampusEntityRow[],
  review: AdminApi['reviewCampusEntity'],
  signal: AbortSignal,
  progress: (done: number) => void,
) {
  let success = 0
  let failed = 0
  let uncertain = 0
  for (const row of rows) {
    if (signal.aborted) break
    try {
      await review(row.id, 'APPROVE', '', signal)
      success++
    } catch (error) {
      if (error instanceof ApiError && error.status >= 400 && error.status < 500) {
        failed++
        if (![400, 404, 409].includes(error.status)) break
      } else {
        uncertain++
        break
      }
    }
    if (!signal.aborted) progress(success + failed)
  }
  return { success, failed, uncertain, remaining: rows.length - success - failed - uncertain }
}
