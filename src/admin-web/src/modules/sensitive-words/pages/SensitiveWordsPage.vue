<script setup lang="ts">
import { Plus, Warning } from '@element-plus/icons-vue'
import { ElSwitch } from 'element-plus'
import { computed, onMounted, ref } from 'vue'

import { api, auth, isDemo } from '../../../app/services'
import ListActionDialog from '../../../common/components/ListActionDialog.vue'
import ListPanel from '../../../common/components/ListPanel.vue'
import { getErrorMessage } from '../../../common/data/http'
import type { PageQuery, SensitiveWordRow } from '../../../common/data/models'
import { formatTime } from '../../../common/logic/query'
import { useListAction } from '../../../common/logic/useListAction'
import { usePagedQuery } from '../../../common/logic/usePagedQuery'
import { validateWord } from '../logic/word'

const mode = ref<'create' | 'edit' | 'toggle' | 'delete'>('create')
const draftWord = ref('')
const draftEnabled = ref(true)
const validation = ref('')
const editor = computed(() => mode.value === 'create' || mode.value === 'edit')
const { query, result, isLoading, error, errorStatus, runQuery, changePage, changePageSize } =
  usePagedQuery<SensitiveWordRow, PageQuery>(
    { page: 1, pageSize: 10 },
    api.listSensitiveWords,
    auth.version,
  )
const messages = {
  create: { title: '新增敏感词', confirm: '保存', success: '敏感词已新增', description: '' },
  edit: { title: '编辑敏感词', confirm: '保存', success: '敏感词已更新', description: '' },
  delete: {
    title: '删除敏感词',
    confirm: '确认删除',
    success: '敏感词已删除',
    description: '删除后该词将不再参与检查。',
  },
} as const
const dialog = computed(() => {
  if (mode.value !== 'toggle') return messages[mode.value]
  return draftEnabled.value
    ? {
        title: '启用敏感词',
        confirm: '确认启用',
        success: '敏感词已启用',
        description: '启用后，该词将用于检查新提交的动态和评论。',
      }
    : {
        title: '停用敏感词',
        confirm: '确认停用',
        success: '敏感词已停用',
        description: '词条仍会保留，停用期间不参与检查。',
      }
})
const action = useListAction({
  write: writeWord,
  refresh: () => runQuery(mode.value === 'create' ? { ...query.value, page: 1 } : query.value),
  successMessage: () => dialog.value.success,
  loading: isLoading,
  listError: error,
  sessionVersion: auth.version,
  keepOpenOnError: (failure) => editor.value && (failure.status === 400 || failure.status === 409),
})
const { target, submitting, feedback, canAct, queryLocked } = action

onMounted(() => void runQuery())

/*
行为：为当前操作设置目标和待确认的值。
实现：表单读取词条原值，状态操作预先显示变更方向。
*/
function openAction(next: typeof mode.value, row?: SensitiveWordRow): void {
  if (!canAct.value) return
  mode.value = next
  draftWord.value = row?.word ?? ''
  draftEnabled.value = next === 'toggle' ? !row?.enabled : (row?.enabled ?? true)
  validation.value = ''
  action.open({ id: row?.id ?? 0, label: row?.word ?? '新词条' })
}

/*
行为：确认输入后只提交一次。
实现：新增与编辑在本地校验，其他操作由确认弹窗提交。
*/
function submitWord(): void {
  if (submitting.value) return
  validation.value = ''
  if (editor.value) {
    try {
      draftWord.value = validateWord(draftWord.value)
    } catch (failure) {
      validation.value = getErrorMessage(failure)
      return
    }
  }
  void action.confirm()
}

/*
行为：调用当前操作对应的敏感词接口。
实现：新增、编辑、切换与删除只发送各自契约所需字段。
*/
async function writeWord(
  id: number,
  signal: InstanceType<typeof globalThis.AbortSignal>,
): Promise<void> {
  if (mode.value === 'delete') return api.deleteSensitiveWord(id, signal)
  if (mode.value === 'toggle') return api.setSensitiveWordEnabled(id, draftEnabled.value, signal)
  const input = { word: draftWord.value, enabled: draftEnabled.value }
  if (mode.value === 'edit') return api.editSensitiveWord(id, input, signal)
  await api.createSensitiveWord(input, signal)
}
</script>

<template>
  <div class="page-heading">
    <div>
      <span class="eyebrow">CONTENT MODERATION</span>
      <h1>敏感词管理</h1>
      <p>维护动态和评论提交时使用的词条。</p>
    </div>
    <span class="page-icon"
      ><el-icon><Warning /></el-icon
    ></span>
  </div>
  <section class="filter-panel word-toolbar" aria-label="敏感词操作">
    <p>
      {{
        isDemo ? '当前操作只影响样例数据。' : '只有启用的词条才参与检查，变更会用于下一次内容提交。'
      }}
    </p>
    <el-button type="primary" :icon="Plus" :disabled="!canAct" @click="openAction('create')"
      >新增敏感词</el-button
    >
  </section>
  <ListPanel
    title="敏感词列表"
    subtitle="查看词条、启用状态与更新时间"
    :loading="isLoading"
    :error="error"
    :error-status="errorStatus"
    :has-result="result !== null"
    :row-count="result?.items.length || 0"
    :total="result?.total || 0"
    :page="result?.page || query.page"
    :page-size="result?.pageSize || query.pageSize"
    :locked="queryLocked"
    :action-feedback="target === null ? feedback : null"
    @retry="!queryLocked && runQuery()"
    @refresh-after-action="action.retryRefresh"
    @change-page="!queryLocked && $event !== query.page && changePage($event)"
    @change-page-size="!queryLocked && $event !== query.pageSize && changePageSize($event)"
  >
    <el-table :data="result?.items" row-key="id" class="management-table">
      <el-table-column prop="word" label="词条" min-width="170" />
      <el-table-column label="状态" width="112">
        <template #default="{ row }">
          <el-tag :type="row.enabled ? 'success' : 'info'" effect="plain">{{
            row.enabled ? '已启用' : '已停用'
          }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="更新时间 · 北京时间" min-width="168">
        <template #default="{ row }">{{ formatTime(row.updatedAt) }}</template>
      </el-table-column>
      <el-table-column label="操作" width="178">
        <template #default="{ row }">
          <el-button link type="primary" :disabled="!canAct" @click="openAction('edit', row)"
            >编辑</el-button
          >
          <el-button link :disabled="!canAct" @click="openAction('toggle', row)">{{
            row.enabled ? '停用' : '启用'
          }}</el-button>
          <el-button link type="danger" :disabled="!canAct" @click="openAction('delete', row)"
            >删除</el-button
          >
        </template>
      </el-table-column>
    </el-table>
  </ListPanel>
  <ListActionDialog
    v-if="target && editor"
    :target="target"
    :title="dialog.title"
    :description="dialog.description"
    :confirm-label="dialog.confirm"
    :submitting="submitting"
    @cancel="action.cancel"
    @confirm="submitWord"
  >
    <el-form label-position="top" :disabled="submitting" @submit.prevent="submitWord">
      <el-form-item label="敏感词" :error="validation">
        <el-input v-model="draftWord" placeholder="输入 1 至 100 个字符" />
      </el-form-item>
      <el-form-item label="状态">
        <ElSwitch v-model="draftEnabled" active-text="启用" inactive-text="停用" />
      </el-form-item>
    </el-form>
    <el-alert
      v-if="!submitting && feedback"
      :title="feedback.message"
      type="error"
      :closable="false"
      show-icon
    />
  </ListActionDialog>
  <ListActionDialog
    v-else
    :target="target"
    :title="dialog.title"
    :description="dialog.description"
    :confirm-label="dialog.confirm"
    :submitting="submitting"
    @cancel="action.cancel"
    @confirm="submitWord"
  />
</template>

<style scoped>
.word-toolbar {
  display: flex;
  gap: 14px;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  color: var(--el-text-color-secondary);
  font-size: 13px;
}
</style>
