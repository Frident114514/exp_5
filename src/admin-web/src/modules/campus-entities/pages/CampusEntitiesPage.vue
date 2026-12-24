<script setup lang="ts">
import {
  CircleCheck,
  CircleClose,
  Picture,
  Refresh,
  Search,
  Stamp,
  View,
} from '@element-plus/icons-vue'
import { ElDescriptions, ElDescriptionsItem, ElDialog, ElOption, ElSelect } from 'element-plus'
import { computed, onMounted, onScopeDispose, ref, shallowRef, watch } from 'vue'

import { api, auth, isDemo, operationLog } from '../../../app/services'
import ListActionDialog from '../../../common/components/ListActionDialog.vue'
import ListPanel from '../../../common/components/ListPanel.vue'
import { getErrorMessage } from '../../../common/data/http'
import type {
  CampusEntityDecision,
  CampusEntityQuery,
  CampusEntityRow,
  CampusEntityStatus,
  CampusEntityType,
} from '../../../common/data/models'
import { formatTime } from '../../../common/logic/query'
import { useListAction } from '../../../common/logic/useListAction'
import { collectPending, approveBatch } from '../logic/batchReview'
import { usePagedQuery } from '../../../common/logic/usePagedQuery'
import {
  demoEntityImage,
  entityCoverUrl,
  entityDetail,
  validateReviewReason,
} from '../logic/campusEntities'

const typeOptions = [
  { value: 'DISH' as const, label: '菜品' },
  { value: 'TEACHER' as const, label: '老师' },
]
const statusOptions = [
  { value: 'PENDING' as const, label: '待审核' },
  { value: 'APPROVED' as const, label: '已通过' },
  { value: 'REJECTED' as const, label: '已拒绝' },
]
const statusLabels: Record<CampusEntityStatus, string> = {
  PENDING: '待审核',
  APPROVED: '已通过',
  REJECTED: '已拒绝',
}
const typeLabels: Record<CampusEntityType, string> = { DISH: '菜品', TEACHER: '老师' }
const type = ref<'' | CampusEntityType>('')
const status = ref<'' | CampusEntityStatus>('PENDING')
const decision = ref<CampusEntityDecision>('APPROVE')
const reason = ref('')
const reasonError = ref('')
const selected = shallowRef<CampusEntityRow | null>(null)
const detail = shallowRef<CampusEntityRow | null>(null)
// img 标签无法携带管理员身份。待审原图和缩略图仅从本站媒体接口加载。
const reviewImages = ref<Record<string, string>>({})
const list = usePagedQuery<CampusEntityRow, CampusEntityQuery>(
  buildQuery(),
  api.listCampusEntities,
  auth.version,
)
const { query, result, isLoading, error, errorStatus } = list
watch([result, detail, auth.version], (_, __, cleanup) => {
  reviewImages.value = {}
  if (isDemo) return
  const session = auth.getRequestSession()
  if (!session) return
  const controller = new globalThis.AbortController()
  const urls = new Set<string>()
  cleanup(() => {
    controller.abort()
    urls.forEach((url) => globalThis.URL.revokeObjectURL(url))
  })
  const paths = new Set<string>()
  for (const row of result.value?.items ?? []) {
    const cover = entityCoverUrl(row.imageUrl)
    if (cover) paths.add(cover)
  }
  if (detail.value?.imageUrl && entityCoverUrl(detail.value.imageUrl))
    paths.add(detail.value.imageUrl)
  for (const path of paths) {
    void globalThis
      .fetch(path, {
        headers: { Authorization: `Bearer ${session.accessToken}` },
        signal: controller.signal,
        redirect: 'error',
      })
      .then(async (response) => {
        if (!response.ok || !response.headers.get('content-type')?.startsWith('image/')) return
        const blob = await response.blob()
        if (controller.signal.aborted) return
        const url = globalThis.URL.createObjectURL(blob)
        urls.add(url)
        reviewImages.value[path] = url
      })
      .catch(() => {
        /* 失败时保留占位图 */
      })
  }
})
const action = useListAction({
  write: (id, signal) => api.reviewCampusEntity(id, decision.value, reason.value, signal),
  refresh: list.runQuery,
  successMessage: () => (decision.value === 'APPROVE' ? '条目已通过' : '条目已拒绝'),
  loading: isLoading,
  listError: error,
  sessionVersion: auth.version,
  keepOpenOnError: (failure) => failure.status === 400 || failure.status === 409,
  onSaved: () => {
    operationLog.record({
      action: decision.value === 'APPROVE' ? 'APPROVE_ENTITY' : 'REJECT_ENTITY',
      target: String(selected.value?.name),
    })
  },
})
const { target, submitting, feedback } = action
const batchOptions = [
  { scope: 'DISH', label: '一键通过菜品' },
  { scope: 'TEACHER', label: '一键通过老师' },
  { scope: 'ALL', label: '全部通过' },
] as const
type BatchScope = (typeof batchOptions)[number]['scope']
const preparing = ref<BatchScope | null>(null)
const batch = shallowRef<CampusEntityRow[]>([])
const processing = ref(false)
const completed = ref(0)
const busy = computed(() => preparing.value !== null || batch.value.length > 0 || processing.value)
const locked = computed(() => action.queryLocked.value || busy.value)
const canAct = computed(() => action.canAct.value && !busy.value)
const dishCount = computed(() => batch.value.filter((row) => row.type === 'DISH').length)
let request: globalThis.AbortController | undefined

function clearBatch() {
  request?.abort()
  request = undefined
  preparing.value = null
  processing.value = false
  batch.value = []
}
watch(auth.version, clearBatch, { flush: 'sync' })
onScopeDispose(clearBatch)

async function prepareBatch(scope: BatchScope) {
  if (!canAct.value) return
  feedback.value = null
  preparing.value = scope
  request = new globalThis.AbortController()
  const { signal } = request
  try {
    const rows = await collectPending(
      api.listCampusEntities,
      scope === 'ALL' ? undefined : scope,
      signal,
    )
    if (signal.aborted) return
    if (rows.length) batch.value = rows
    else feedback.value = { type: 'info', message: '该范围内没有待审核条目' }
  } catch (failure) {
    if (!signal.aborted) feedback.value = { type: 'error', message: getErrorMessage(failure) }
  } finally {
    if (!signal.aborted) preparing.value = null
  }
}

async function confirmBatch() {
  if (!request || !batch.value.length || processing.value) return
  const { signal } = request
  processing.value = true
  completed.value = 0
  try {
    const counts = await approveBatch(batch.value, api.reviewCampusEntity, signal, (done) => {
      completed.value = done
    })
    if (signal.aborted) return
    const { success, failed, uncertain, remaining } = counts
    const summary =
      '成功 ' +
      success +
      ' 条，失败 ' +
      failed +
      ' 条' +
      (uncertain ? '，结果待核对 ' + uncertain + ' 条' : '') +
      (remaining ? '，未处理 ' + remaining + ' 条' : '')
    batch.value = []
    if (success) operationLog.record({ action: 'APPROVE_ENTITY', target: '批量审核 · ' + summary })
    feedback.value = {
      type: failed || uncertain || remaining ? 'warning' : 'success',
      message: (remaining ? '批量审核已停止，' : '批量审核完成，') + summary,
    }
    await list.runQuery()
  } finally {
    if (!signal.aborted) clearBatch()
  }
}
const dialog = {
  APPROVE: {
    title: '通过条目',
    confirm: '确认通过',
    description: '通过后，该条目对所有用户公开，可以评分、点赞并参与榜单。',
    confirmType: 'primary' as const,
  },
  REJECT: {
    title: '拒绝条目',
    confirm: '确认拒绝',
    description: '拒绝后条目不公开，提交者可以修改后重新提交审核。',
    confirmType: 'danger' as const,
  },
}

onMounted(() => void list.runQuery())
watch(auth.version, () => (detail.value = null), { flush: 'sync' })

/*
行为：把筛选草稿转换为条目查询。
实现：空字符串表示不限制，不发送给服务端。
*/
function buildQuery(page = 1, pageSize = 10): CampusEntityQuery {
  return { type: type.value || undefined, status: status.value || undefined, page, pageSize }
}

/*
行为：按当前类型和状态从第一页查询。
实现：沿用用户选择的每页数量。
*/
async function search(): Promise<void> {
  if (locked.value) return
  await list.runQuery(buildQuery(1, query.value.pageSize))
}

/*
行为：恢复默认的待审核列表。
实现：清空类型后使用同一个查询入口。
*/
async function reset(): Promise<void> {
  if (locked.value) return
  type.value = ''
  status.value = 'PENDING'
  await search()
}

/*
行为：打开条目的审核确认。
实现：记录决定和目标条目，拒绝理由每次从空白开始。
*/
function openReview(row: CampusEntityRow, next: CampusEntityDecision): void {
  if (!canAct.value || row.status !== 'PENDING') return
  decision.value = next
  selected.value = row
  reason.value = ''
  reasonError.value = ''
  action.open({ id: row.id, label: row.name })
}

/*
行为：校验拒绝理由后提交一次审核。
实现：通过不需要理由；拒绝理由不合法时保留确认框和输入。
*/
function submit(): void {
  if (submitting.value || !target.value) return
  reasonError.value = ''
  if (decision.value === 'REJECT') {
    try {
      reason.value = validateReviewReason(reason.value)
    } catch (failure) {
      reasonError.value = getErrorMessage(failure)
      return
    }
  }
  void action.confirm()
}
</script>

<template>
  <div class="page-heading">
    <div>
      <span class="eyebrow">CAMPUS ENTRIES</span>
      <h1>条目审核</h1>
      <p>审核用户提交的菜品和老师条目，通过后才对用户公开。</p>
    </div>
    <span class="page-icon"
      ><el-icon><Stamp /></el-icon
    ></span>
  </div>
  <section class="filter-panel" aria-label="条目筛选条件">
    <el-form
      label-position="left"
      class="entity-filter-form"
      :disabled="locked"
      @submit.prevent="search"
    >
      <el-form-item label="类型">
        <el-select v-model="type" placeholder="全部类型">
          <el-option
            v-for="option in typeOptions"
            :key="option.value"
            :label="option.label"
            :value="option.value"
          />
        </el-select>
      </el-form-item>
      <el-form-item label="状态">
        <el-select v-model="status" placeholder="全部状态">
          <el-option
            v-for="option in statusOptions"
            :key="option.value"
            :label="option.label"
            :value="option.value"
          />
        </el-select>
      </el-form-item>
      <div class="filter-actions">
        <el-button type="primary" native-type="submit" :icon="Search">查询</el-button>
        <el-button :icon="Refresh" @click="reset">重置</el-button>
      </div>
    </el-form>
  </section>
  <ListPanel
    title="条目列表"
    subtitle="只有待审核的条目可以操作"
    empty-text="没有符合条件的条目"
    :loading="isLoading"
    :error="error"
    :error-status="errorStatus"
    :has-result="result !== null"
    :row-count="result?.items.length || 0"
    :total="result?.total || 0"
    :page="result?.page || query.page"
    :page-size="result?.pageSize || query.pageSize"
    :locked="locked"
    :action-feedback="feedback"
    @retry="!locked && list.runQuery()"
    @refresh-after-action="action.retryRefresh"
    @change-page="!locked && $event !== query.page && list.changePage($event)"
    @change-page-size="!locked && $event !== query.pageSize && list.changePageSize($event)"
  >
    <template #toolbar>
      <div class="batch-toolbar">
        <span>批量审核覆盖所有分页的待审条目，不受上方筛选影响。</span>
        <div class="batch-buttons">
          <el-button
            v-for="option in batchOptions"
            :key="option.scope"
            :type="option.scope === 'ALL' ? 'primary' : 'default'"
            :loading="preparing === option.scope"
            :disabled="!canAct"
            @click="prepareBatch(option.scope)"
            >{{ option.label }}</el-button
          >
        </div>
      </div>
    </template>
    <el-table :data="result?.items" row-key="id" class="management-table">
      <el-table-column label="条目" min-width="260">
        <template #default="{ row }">
          <div class="post-cell">
            <span class="post-thumb" :class="`type-${row.type === 'DISH' ? 'image' : 'text'}`">
              <img v-if="isDemo && row.imageUrl" :src="demoEntityImage(row.name)" alt="" />
              <img
                v-else-if="!isDemo && reviewImages[entityCoverUrl(row.imageUrl) || '']"
                :src="reviewImages[entityCoverUrl(row.imageUrl) || '']"
                alt=""
                loading="lazy"
                decoding="async"
              />
              <span v-else-if="row.type === 'TEACHER'" class="table-avatar">{{
                row.name.slice(0, 1)
              }}</span>
              <el-icon v-else><Picture /></el-icon>
            </span>
            <div class="post-cell-body">
              <p class="post-excerpt entity-name">{{ row.name }}</p>
              <span class="media-summary">{{ entityDetail(row) || '未填写区分信息' }}</span>
            </div>
          </div>
        </template>
      </el-table-column>
      <el-table-column label="类型" width="84">
        <template #default="{ row }">{{ typeLabels[row.type as CampusEntityType] }}</template>
      </el-table-column>
      <el-table-column label="提交" min-width="150">
        <template #default="{ row }">
          <div class="author-cell">
            <strong>用户 #{{ row.submittedBy }}</strong>
            <span>{{ formatTime(row.createdAt) }}</span>
          </div>
        </template>
      </el-table-column>
      <el-table-column label="状态" width="96">
        <template #default="{ row }">
          <el-tag
            :type="
              row.status === 'PENDING'
                ? 'warning'
                : row.status === 'APPROVED'
                  ? 'success'
                  : 'danger'
            "
            effect="plain"
          >
            {{ statusLabels[row.status as CampusEntityStatus] }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="审核记录" min-width="200">
        <template #default="{ row }">
          <template v-if="row.reviewedAt">
            <div class="author-cell">
              <strong>管理员 #{{ row.reviewedBy }}</strong>
              <span>{{ formatTime(row.reviewedAt) }}</span>
              <span v-if="row.reviewReason" class="entity-reason"
                >理由：{{ row.reviewReason }}</span
              >
            </div>
          </template>
          <span v-else class="muted">尚未审核</span>
        </template>
      </el-table-column>
      <el-table-column label="操作" width="232">
        <template #default="{ row }">
          <template v-if="row.status === 'PENDING'">
            <el-button
              link
              type="primary"
              :icon="CircleCheck"
              :disabled="!canAct"
              @click="openReview(row, 'APPROVE')"
              >通过</el-button
            >
            <el-button
              link
              type="danger"
              :icon="CircleClose"
              :disabled="!canAct"
              @click="openReview(row, 'REJECT')"
              >拒绝</el-button
            >
          </template>
          <el-button link :icon="View" @click="detail = row">详情</el-button>
        </template>
      </el-table-column>
    </el-table>
  </ListPanel>
  <ListActionDialog
    v-if="batch.length"
    :target="{ id: 0, label: '批量通过' }"
    title="确认批量通过"
    description="通过后将公开本批条目"
    :confirm-label="'确认通过 ' + batch.length + ' 条'"
    confirm-type="primary"
    :submitting="processing"
    @cancel="clearBatch"
    @confirm="confirmBatch"
  >
    <strong>菜品 {{ dishCount }} 条，老师 {{ batch.length - dishCount }} 条</strong>
    <p>通过后将向所有用户公开以下条目，包含其他分页。新提交的条目不会加入本批。</p>
    <ul class="batch-list">
      <li v-for="row in batch" :key="row.id">
        {{ typeLabels[row.type] }} · {{ row.name }} · {{ entityDetail(row) }}
      </li>
    </ul>
    <p v-if="processing" role="status">
      已处理 {{ completed }} / {{ batch.length }} 条，请保持页面打开。
    </p>
  </ListActionDialog>
  <ListActionDialog
    v-if="target && selected"
    :target="target"
    :title="dialog[decision].title"
    :description="dialog[decision].description"
    :confirm-label="dialog[decision].confirm"
    :confirm-type="dialog[decision].confirmType"
    :submitting="submitting"
    @cancel="action.cancel"
    @confirm="submit"
  >
    <p class="entity-dialog-description">{{ dialog[decision].description }}</p>
    <el-form
      v-if="decision === 'REJECT'"
      label-position="top"
      :disabled="submitting"
      @submit.prevent="submit"
    >
      <el-form-item label="拒绝理由" :error="reasonError">
        <el-input
          v-model="reason"
          type="textarea"
          :rows="3"
          :maxlength="500"
          placeholder="说明条目的问题"
          @input="reasonError = ''"
        />
      </el-form-item>
    </el-form>
    <div v-if="feedback && feedback.type === 'error'" class="entity-dialog-error">
      <el-alert :title="feedback.message" type="error" :closable="false" show-icon />
    </div>
  </ListActionDialog>
  <el-dialog
    :model-value="detail !== null"
    title="条目详情"
    width="min(560px, calc(100vw - 36px))"
    @update:model-value="!$event && (detail = null)"
  >
    <ElDescriptions v-if="detail" :column="1" border>
      <ElDescriptionsItem label="类型">{{ typeLabels[detail.type] }}</ElDescriptionsItem>
      <ElDescriptionsItem label="名称">{{ detail.name }}</ElDescriptionsItem>
      <ElDescriptionsItem v-if="detail.type === 'DISH'" label="位置">{{
        entityDetail(detail)
      }}</ElDescriptionsItem>
      <ElDescriptionsItem v-if="detail.type === 'DISH'" label="位置说明">{{
        detail.locationDescription || '未填写'
      }}</ElDescriptionsItem>
      <ElDescriptionsItem v-if="detail.type === 'TEACHER'" label="院系">{{
        detail.department
      }}</ElDescriptionsItem>
      <ElDescriptionsItem label="图片">
        <img
          v-if="isDemo && detail.imageUrl"
          class="entity-image"
          :src="demoEntityImage(detail.name)"
          alt="样例图片"
        />
        <span v-else-if="!entityCoverUrl(detail.imageUrl)">{{ detail.imageUrl || '无' }}</span>
        <img
          v-else-if="detail.imageUrl && reviewImages[detail.imageUrl]"
          class="entity-image"
          :src="reviewImages[detail.imageUrl]"
          alt="条目图片"
        />
        <span v-else>暂无预览</span>
      </ElDescriptionsItem>
      <ElDescriptionsItem label="状态">{{ statusLabels[detail.status] }}</ElDescriptionsItem>
      <ElDescriptionsItem label="本月评分">
        {{ detail.rating.average === null ? '暂无评分' : `${detail.rating.average} 分` }}（{{
          detail.rating.count
        }}
        人）
      </ElDescriptionsItem>
      <ElDescriptionsItem v-if="detail.status === 'APPROVED'" label="本月入榜资格">
        {{
          detail.rankingEligible === undefined
            ? '暂无入榜信息'
            : detail.rankingEligible
              ? '已达到入榜人数'
              : '评价人数不足，暂未入榜'
        }}
      </ElDescriptionsItem>
      <ElDescriptionsItem v-if="detail.historicalRating" label="历月评分">
        {{
          detail.historicalRating.average === null
            ? '暂无评分'
            : detail.historicalRating.average + ' 分'
        }}（{{ detail.historicalRating.count }} 票）
      </ElDescriptionsItem>
      <ElDescriptionsItem label="提交人">用户 #{{ detail.submittedBy }}</ElDescriptionsItem>
      <ElDescriptionsItem label="提交时间"
        >{{ formatTime(detail.createdAt) }}（北京时间）</ElDescriptionsItem
      >
      <ElDescriptionsItem label="审核记录">
        <template v-if="detail.reviewedAt">
          管理员 #{{ detail.reviewedBy }} · {{ formatTime(detail.reviewedAt) }}
          <template v-if="detail.reviewReason"> · {{ detail.reviewReason }}</template>
        </template>
        <template v-else>尚未审核</template>
      </ElDescriptionsItem>
    </ElDescriptions>
    <template #footer><el-button @click="detail = null">关闭</el-button></template>
  </el-dialog>
</template>

<style scoped>
.batch-toolbar,
.batch-buttons {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.batch-toolbar {
  justify-content: space-between;
  color: var(--el-text-color-secondary);
  font-size: 13px;
}
.batch-buttons .el-button {
  margin: 0;
}
.batch-list {
  max-height: 30vh;
  overflow: auto;
  overflow-wrap: anywhere;
  padding-left: 20px;
  line-height: 1.8;
}
.entity-filter-form {
  display: flex;
  align-items: center;
  gap: 16px;
}
.entity-filter-form .el-form-item {
  flex: 0 1 220px;
}
.entity-filter-form .el-select {
  width: 100%;
}
.entity-name {
  -webkit-line-clamp: 1;
}
.entity-reason {
  color: var(--el-color-warning);
}
.entity-dialog-error {
  margin-top: 14px;
}
.entity-dialog-description {
  margin: 0 0 16px;
  color: var(--el-text-color-regular);
  line-height: 1.7;
}
.entity-image {
  display: block;
  max-width: 100%;
  max-height: 240px;
  border-radius: 8px;
}
@media (max-width: 760px) {
  .entity-filter-form {
    flex-wrap: wrap;
  }
  .entity-filter-form .el-form-item {
    flex: 1 1 100%;
  }
}
</style>
