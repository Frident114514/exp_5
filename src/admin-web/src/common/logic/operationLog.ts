import { shallowRef } from 'vue'

import { beijingDay } from '../data/calendar'

export interface OperationRecord {
  /** 与管理动作对应的英文标识，供界面映射为固定名称。 */
  action: string
  /** 被操作对象的说明，例如用户账号或词条正文。 */
  target: string
}

export interface OperationEntry extends OperationRecord {
  id: number
  /** 带时区的 ISO 8601 时间。 */
  at: string
}

export const OPERATION_LOG_LIMIT = 20
const OPERATION_LABELS: Record<string, string> = {
  DISABLE_USER: '禁用用户',
  DELETE_POST: '删除动态',
  CREATE_WORD: '新增敏感词',
  EDIT_WORD: '编辑敏感词',
  ENABLE_WORD: '启用敏感词',
  DISABLE_WORD: '停用敏感词',
  BATCH_ENABLE_WORDS: '批量启用敏感词',
  BATCH_DISABLE_WORDS: '批量停用敏感词',
  DELETE_WORD: '删除敏感词',
  BLOCK_HOT_TERM: '屏蔽热搜词',
  RESTORE_HOT_TERM: '恢复热搜词',
  APPROVE_ENTITY: '通过条目',
  REJECT_ENTITY: '拒绝条目',
}

/*
行为：读取标签页中保存的本次登录操作。
实现：校验每条记录的形状，存储不可用或内容损坏时按没有记录处理。
*/
function readEntries(storage: Pick<Storage, 'getItem'> | null, key: string): OperationEntry[] {
  try {
    const input: unknown = JSON.parse(storage?.getItem(key) || '[]')
    if (!Array.isArray(input)) return []
    return input
      .filter(
        (item): item is OperationEntry =>
          typeof item === 'object' &&
          item !== null &&
          typeof item.id === 'number' &&
          typeof item.action === 'string' &&
          typeof item.target === 'string' &&
          typeof item.at === 'string',
      )
      .sort((left, right) => right.id - left.id)
      .slice(0, OPERATION_LOG_LIMIT)
  } catch {
    return []
  }
}

/*
行为：在当前标签页内记录管理员已成功的操作。
实现：新记录放在最前并限制数量；服务端日志的查询接口由后端提供，这里只保存本次登录的实际操作。
*/
export function createOperationLog(
  storage: Pick<Storage, 'getItem' | 'setItem' | 'removeItem'> | null,
  key: string,
) {
  const entries = shallowRef<OperationEntry[]>(readEntries(storage, key))

  function record(input: OperationRecord, now = new Date()): void {
    const next = [
      { ...input, id: (entries.value[0]?.id ?? 0) + 1, at: now.toISOString() },
      ...entries.value,
    ].slice(0, OPERATION_LOG_LIMIT)
    entries.value = next
    try {
      storage?.setItem(key, JSON.stringify(next))
    } catch {
      // 存储被浏览器拒绝时，记录仍保留在当前页面内存中。
    }
  }

  function clear(): void {
    entries.value = []
    try {
      storage?.removeItem(key)
    } catch {
      // 无法清除时，下次登录会从空列表开始显示。
    }
  }

  return { entries, record, clear }
}

/*
行为：按北京时间显示操作发生的时刻。
实现：当天记录显示时分，更早的记录补上日期。
*/
export function formatOperationTime(timestamp: string, today = beijingDay()): string {
  const parts = new Intl.DateTimeFormat('zh-CN', {
    timeZone: 'Asia/Shanghai',
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
    hour12: false,
  }).formatToParts(new Date(timestamp))
  const read = (type: Intl.DateTimeFormatPartTypes) =>
    parts.find((part) => part.type === type)?.value
  const date = `${read('month')}-${read('day')}`
  return `${date === today.slice(5) ? '今天' : date} ${read('hour')}:${read('minute')}`
}

/*
行为：把操作标识转换为后台使用的固定名称。
实现：未登记的标识显示为“管理操作”，避免界面出现空白。
*/
export function operationLabel(action: string): string {
  return OPERATION_LABELS[action] ?? '管理操作'
}

export type OperationLog = ReturnType<typeof createOperationLog>
