import { ApiError } from '../../../common/data/http'
import type { SensitiveWordRow } from '../../../common/data/models'

export interface BatchToggleResult {
  /** 状态已按要求修改的词条。 */
  changed: SensitiveWordRow[]
  /** 已处于目标状态、未发送请求的词条。 */
  skipped: SensitiveWordRow[]
  /** 服务端明确拒绝的词条及原因。 */
  failed: { word: string; reason: string }[]
  /** 响应未能确认的词条，需要刷新后核对。 */
  uncertain: SensitiveWordRow[]
}

/*
行为：逐个切换所选词条的启用状态。
实现：复用单条状态接口并依次提交；任一条失败不回滚已成功的词条，结果按原因分类。
*/
export async function toggleWordsInBatch(
  rows: SensitiveWordRow[],
  enabled: boolean,
  write: (id: number, enabled: boolean, signal: AbortSignal) => Promise<void>,
  signal: AbortSignal,
): Promise<BatchToggleResult> {
  const result: BatchToggleResult = { changed: [], skipped: [], failed: [], uncertain: [] }
  for (const row of rows) {
    if (row.enabled === enabled) {
      result.skipped.push(row)
      continue
    }
    try {
      await write(row.id, enabled, signal)
      result.changed.push(row)
    } catch (failure) {
      if (signal.aborted) throw failure
      if (
        failure instanceof ApiError &&
        failure.status >= 400 &&
        failure.status < 500 &&
        failure.code !== 'INVALID_RESPONSE'
      ) {
        result.failed.push({ word: row.word, reason: failure.message })
      } else {
        result.uncertain.push(row)
      }
    }
  }
  return result
}

/*
行为：把批量切换的结果整理为一句可读提示。
实现：同时说明成功、跳过、失败和待核对的词条数量，待核对时提醒刷新列表。
*/
export function batchToggleMessage(result: BatchToggleResult, enabled: boolean): string {
  const verb = enabled ? '启用' : '停用'
  const parts = [`已${verb} ${result.changed.length} 个词条`]
  if (result.skipped.length) parts.push(`${result.skipped.length} 个已是${verb}状态`)
  if (result.failed.length) {
    const detail = result.failed.map((item) => `${item.word}（${item.reason}）`).join('、')
    parts.push(`${result.failed.length} 个失败：${detail}`)
  }
  if (result.uncertain.length) parts.push(`${result.uncertain.length} 个结果未确认，请刷新核对`)
  return parts.join('；')
}
