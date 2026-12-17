<script setup lang="ts">
import { Plus, Warning } from '@element-plus/icons-vue'
import { ElSwitch } from 'element-plus'
import { computed, onMounted, ref, shallowRef, watch } from 'vue'

import { api, auth, isDemo, operationLog } from '../../../app/services'
import ListActionDialog from '../../../common/components/ListActionDialog.vue'
import ListPanel from '../../../common/components/ListPanel.vue'
import { getErrorMessage } from '../../../common/data/http'
import type { PageQuery, SensitiveWordRow } from '../../../common/data/models'
import { formatTime } from '../../../common/logic/query'
import { useListAction } from '../../../common/logic/useListAction'
import { usePagedQuery } from '../../../common/logic/usePagedQuery'
import { batchToggleMessage, toggleWordsInBatch } from '../logic/batch'
import { validateWord } from '../logic/word'

/** create 与 edit 使用右侧表单，row 表示正在确认列表行的启用、停用或删除。 */
type PanelMode = 'create' | 'edit' | 'row'

const messages = {
  create: { title: '新增敏感词', success: '敏感词已新增', action: 'CREATE_WORD' },
  edit: { title: '编辑敏感词', success: '敏感词已更新', action: 'EDIT_WORD' },
  toggle: {
    enable: {
      title: '启用敏感词',
      confirm: '确认启用',
      success: '敏感词已启用',
      action: 'ENABLE_WORD',
      description: '启用后，该词将用于检查新提交的动态和评论。',
    },
    disable: {
      title: '停用敏感词',
      confirm: '确认停用',
      success: '敏感词已停用',
      action: 'DISABLE_WORD',
      description: '词条仍会保留，停用期间不参与检查。',
    },
  },
  delete: {
    title: '删除敏感词',
    confirm: '确认删除',
    success: '敏感词已删除',
    action: 'DELETE_WORD',
    description: '删除后该词将不再参与检查。',
  },
} as const
const mode = ref<PanelMode>('create')
const rowDeleting = ref(false)
const editing = shallowRef<SensitiveWordRow | null>(null)
const rowLabel = ref('')
const draftWord = ref('')
const draftEnabled = ref(true)
const validation = ref('')
const pendingMessage = ref('')
const selected = shallowRef<SensitiveWordRow[]>([])
const batchEnabled = ref(true)
const batchMessage = ref('')
const batchWarning = ref(false)
const { query, result, isLoading, error, errorStatus, runQuery, changePage, changePageSize } =
  usePagedQuery<SensitiveWordRow, PageQuery>(
    { page: 1, pageSize: 10 },
    api.listSensitiveWords,
    auth.version,
  )
const rowDialog = computed(() => {
  if (rowDeleting.value) return messages.delete
  return draftEnabled.value ? messages.toggle.enable : messages.toggle.disable
})
const action = useListAction({
  write: writeWord,
  refresh: () => runQuery(mode.value === 'create' ? { ...query.value, page: 1 } : query.value),
  successMessage: () => pendingMessage.value,
  loading: isLoading,
  listError: error,
  sessionVersion: auth.version,
  keepOpenOnError: (failure) =>
    mode.value !== 'row' && (failure.status === 400 || failure.status === 409),
  onSaved: () => {
    operationLog.record({
      action: mode.value === 'row' ? rowDialog.value.action : messages[mode.value].action,
      target: mode.value === 'row' ? rowLabel.value : draftWord.value,
    })
    resetForm()
  },
})
const { target, submitting, feedback, canAct, queryLocked } = action
const batch = useListAction({
  write: writeBatch,
  refresh: () => runQuery(query.value),
  successMessage: () => batchMessage.value,
  savedType: () => (batchWarning.value ? 'warning' : 'success'),
  loading: isLoading,
  listError: error,
  sessionVersion: auth.version,
  onSaved: () => {
    operationLog.record({
      action: batchEnabled.value ? 'BATCH_ENABLE_WORDS' : 'BATCH_DISABLE_WORDS',
      target: `共 ${selected.value.length} 个词条`,
    })
    selected.value = []
  },
})
const locked = computed(() => queryLocked.value || batch.queryLocked.value)
const rowCanAct = computed(() => canAct.value && !batch.queryLocked.value)
const batchCanAct = computed(
  () => batch.canAct.value && !queryLocked.value && selected.value.length > 0,
)
const panelFeedback = computed(() =>
  batch.feedback.value ? batch.feedback.value : mode.value === 'row' ? feedback.value : null,
)
const formFeedback = computed(() => (mode.value === 'row' ? null : feedback.value))

onMounted(() => void runQuery())
watch(
  auth.version,
  () => {
    resetForm()
    selected.value = []
  },
  { flush: 'sync' },
)

/*
行为：恢复为空白的新增表单。
实现：清空输入、校验提示和编辑对象，不改变列表。
*/
function resetForm(): void {
  mode.value = 'create'
  editing.value = null
  draftWord.value = ''
  draftEnabled.value = true
  validation.value = ''
}

/*
行为：放弃当前编辑并回到新增状态。
实现：同时关闭保存失败后保留的确认状态。
*/
function cancelEdit(): void {
  action.cancel()
  resetForm()
}

/*
行为：在右侧表单中修改已有词条。
实现：带入词条原值，保存前可取消并回到新增状态。
*/
function startEdit(row: SensitiveWordRow): void {
  if (!rowCanAct.value) return
  mode.value = 'edit'
  editing.value = row
  draftWord.value = row.word
  draftEnabled.value = row.enabled
  validation.value = ''
}

/*
行为：为行内启用、停用或删除设置待确认的词条。
实现：状态操作预先显示变更方向，并记录对应的提示和操作名称。
*/
function openRowAction(kind: 'toggle' | 'delete', row: SensitiveWordRow): void {
  if (!rowCanAct.value) return
  mode.value = 'row'
  rowDeleting.value = kind === 'delete'
  draftEnabled.value = kind === 'toggle' ? !row.enabled : row.enabled
  rowLabel.value = row.word
  pendingMessage.value = rowDialog.value.success
  action.open({ id: row.id, label: row.word })
}

/*
行为：校验右侧表单并提交新增或修改。
实现：只做本地格式校验，重复词等规则由服务端判定并保留输入。
*/
function saveForm(): void {
  if (submitting.value || batch.queryLocked.value) return
  validation.value = ''
  try {
    draftWord.value = validateWord(draftWord.value)
  } catch (failure) {
    validation.value = getErrorMessage(failure)
    return
  }
  pendingMessage.value = messages[mode.value === 'edit' ? 'edit' : 'create'].success
  action.open({ id: editing.value?.id ?? 0, label: draftWord.value })
  void action.confirm()
}

/*
行为：打开批量启用或停用的确认框。
实现：只处理当前页已勾选的词条，确认后逐条提交。
*/
function openBatch(enabled: boolean): void {
  if (!batchCanAct.value) return
  batchEnabled.value = enabled
  batch.open({ id: 0, label: `已勾选 ${selected.value.length} 个词条` })
}

/*
行为：调用当前操作对应的敏感词接口。
实现：新增、编辑、切换与删除只发送各自契约所需字段。
*/
async function writeWord(
  id: number,
  signal: InstanceType<typeof globalThis.AbortSignal>,
): Promise<void> {
  if (mode.value === 'row') {
    if (rowDeleting.value) return api.deleteSensitiveWord(id, signal)
    return api.setSensitiveWordEnabled(id, draftEnabled.value, signal)
  }
  const input = { word: draftWord.value, enabled: draftEnabled.value }
  if (editing.value) return api.editSensitiveWord(id, input, signal)
  await api.createSensitiveWord(input, signal)
}

/*
行为：逐条提交勾选词条的状态变更。
实现：复用单条状态接口，汇总成功、失败和待核对的数量作为操作提示。
*/
async function writeBatch(
  _id: number,
  signal: InstanceType<typeof globalThis.AbortSignal>,
): Promise<void> {
  const result = await toggleWordsInBatch(
    selected.value,
    batchEnabled.value,
    api.setSensitiveWordEnabled,
    signal,
  )
  batchMessage.value = batchToggleMessage(result, batchEnabled.value)
  batchWarning.value = result.failed.length > 0 || result.uncertain.length > 0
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
  <p class="word-notice">
    {{
      isDemo ? '当前操作只影响样例数据。' : '只有启用的词条才参与检查，变更会用于下一次内容提交。'
    }}
  </p>
  <div class="word-layout">
    <ListPanel
      class="word-list"
      title="敏感词列表"
      subtitle="查看词条、启用状态与更新时间"
      :loading="isLoading"
      :error="errorStatus === 404 ? '词库暂时不可用，请稍后重试或联系管理员。' : error"
      :error-status="errorStatus"
      :has-result="result !== null"
      :row-count="result?.items.length || 0"
      :total="result?.total || 0"
      :page="result?.page || query.page"
      :page-size="result?.pageSize || query.pageSize"
      :locked="locked"
      :action-feedback="panelFeedback"
      @retry="!locked && runQuery()"
      @refresh-after-action="
        batch.feedback.value?.recovery ? batch.retryRefresh() : action.retryRefresh()
      "
      @change-page="!locked && $event !== query.page && changePage($event)"
      @change-page-size="!locked && $event !== query.pageSize && changePageSize($event)"
    >
      <template #toolbar>
        <div class="word-batch">
          <span>已勾选 {{ selected.length }} 项</span>
          <div class="filter-actions">
            <el-button
              size="small"
              type="primary"
              plain
              :disabled="!batchCanAct"
              @click="openBatch(true)"
              >批量启用</el-button
            >
            <el-button size="small" plain :disabled="!batchCanAct" @click="openBatch(false)"
              >批量停用</el-button
            >
          </div>
        </div>
      </template>
      <el-table
        :data="result?.items"
        row-key="id"
        class="management-table"
        @selection-change="selected = $event"
      >
        <el-table-column type="selection" width="44" :selectable="() => rowCanAct" />
        <el-table-column label="词条" min-width="170">
          <template #default="{ row }"
            ><strong class="word-text">{{ row.word }}</strong></template
          >
        </el-table-column>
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
            <el-button link type="primary" :disabled="!rowCanAct" @click="startEdit(row)"
              >编辑</el-button
            >
            <el-button link :disabled="!rowCanAct" @click="openRowAction('toggle', row)">{{
              row.enabled ? '停用' : '启用'
            }}</el-button>
            <el-button
              link
              type="danger"
              :disabled="!rowCanAct"
              @click="openRowAction('delete', row)"
              >删除</el-button
            >
          </template>
        </el-table-column>
      </el-table>
    </ListPanel>

    <section class="list-panel word-form">
      <template v-if="mode !== 'row'">
        <header class="word-form-heading">
          <h2>{{ messages[mode].title }}</h2>
          <el-button v-if="editing" link :disabled="submitting" @click="cancelEdit"
            >取消编辑</el-button
          >
        </header>
        <el-form
          label-position="top"
          :disabled="submitting || batch.queryLocked.value"
          @submit.prevent="saveForm"
        >
          <el-form-item label="敏感词" :error="validation">
            <el-input v-model="draftWord" placeholder="输入 1 至 100 个字符" />
          </el-form-item>
          <el-form-item label="状态">
            <ElSwitch v-model="draftEnabled" active-text="启用" inactive-text="停用" />
          </el-form-item>
          <el-button
            class="word-form-submit"
            type="primary"
            native-type="submit"
            :icon="Plus"
            :loading="submitting"
            >{{ editing ? '保存修改' : '保存词条' }}</el-button
          >
        </el-form>
        <div v-if="formFeedback" class="query-feedback word-form-feedback">
          <el-alert
            :title="formFeedback.message"
            :type="formFeedback.type"
            :closable="false"
            show-icon
          />
          <el-button
            v-if="formFeedback.recovery && errorStatus !== 401"
            :disabled="isLoading"
            @click="action.retryRefresh"
            >刷新列表</el-button
          >
        </div>
      </template>
      <template v-else>
        <header class="word-form-heading"><h2>新增敏感词</h2></header>
        <p class="word-form-hint">在列表中对词条选择编辑、启用、停用或删除。</p>
        <el-button type="primary" plain :icon="Plus" :disabled="!rowCanAct" @click="resetForm"
          >填写新词条</el-button
        >
      </template>
    </section>
  </div>
  <ListActionDialog
    v-if="target && mode === 'row'"
    :target="target"
    :title="rowDialog.title"
    :description="rowDialog.description"
    :confirm-label="rowDialog.confirm"
    :submitting="submitting"
    @cancel="action.cancel"
    @confirm="action.confirm"
  />
  <ListActionDialog
    :target="batch.target.value"
    :title="batchEnabled ? '批量启用敏感词' : '批量停用敏感词'"
    description="逐个提交已勾选的词条；已是目标状态的词条保持不变。"
    :confirm-label="batchEnabled ? '确认启用' : '确认停用'"
    :submitting="batch.submitting.value"
    @cancel="batch.cancel"
    @confirm="batch.confirm"
  />
</template>

<style scoped>
.word-notice {
  margin: -12px 0 18px;
  color: var(--el-text-color-secondary);
  font-size: 13px;
}
.word-layout {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 318px;
  gap: 20px;
  align-items: start;
}
.word-form {
  position: sticky;
  top: 20px;
  padding: 20px;
}
.word-form-heading {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 18px;
}
.word-form-heading h2 {
  font-size: 15px;
}
.word-form-hint {
  margin: 0 0 16px;
  color: var(--el-text-color-secondary);
  font-size: 13px;
}
.word-form-submit {
  width: 100%;
}
.word-form-feedback {
  margin: 4px 0 0;
}
.word-text {
  color: var(--el-text-color-primary);
  font-size: 12px;
  font-weight: 500;
}
@media (max-width: 1100px) {
  .word-layout {
    grid-template-columns: minmax(0, 1fr);
  }
  .word-form {
    position: static;
    order: -1;
  }
}
</style>
