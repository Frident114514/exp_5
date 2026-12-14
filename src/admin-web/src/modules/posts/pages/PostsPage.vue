<script setup lang="ts">
import { Document, Picture, Refresh, Search, VideoCamera } from '@element-plus/icons-vue'
import { ElOption, ElSelect } from 'element-plus'
import { onMounted, reactive, ref, shallowRef, watch } from 'vue'

import { api, auth, isDemo, operationLog } from '../../../app/services'
import ListActionDialog from '../../../common/components/ListActionDialog.vue'
import ListPanel from '../../../common/components/ListPanel.vue'
import { getErrorMessage } from '../../../common/data/http'
import type { AidStatus, PostKind, PostQuery, PostRow } from '../../../common/data/models'
import { buildPostQuery, formatTime } from '../../../common/logic/query'
import type { PostFilters } from '../../../common/logic/query'
import { useListAction } from '../../../common/logic/useListAction'
import { usePagedQuery } from '../../../common/logic/usePagedQuery'
import PostPreviewDialog from '../components/PostPreviewDialog.vue'
import {
  AID_STATUS_LABELS,
  AID_STATUS_OPTIONS,
  CONTENT_TYPE_LABELS,
  POST_KIND_TAG_TYPES,
  POST_KIND_LABELS,
  POST_KIND_OPTIONS,
  appointmentSummary,
  postContentType,
  postCoverUrl,
} from '../logic/postDisplay'

const emptyFilters: PostFilters = {
  keyword: '',
  authorId: '',
  from: '',
  to: '',
  tag: '',
  kind: '',
  aidStatus: '',
}
const filters = reactive<PostFilters>({ ...emptyFilters })
const filterError = ref('')
const list = usePagedQuery<PostRow, PostQuery>(
  buildPostQuery(emptyFilters),
  api.listPosts,
  auth.version,
)
const { query, result, isLoading, error, errorStatus } = list
const action = useListAction({
  successMessage: '动态已删除',
  write: api.deletePost,
  refresh: list.runQuery,
  loading: isLoading,
  listError: error,
  sessionVersion: auth.version,
  onSaved: (target) => operationLog.record({ action: 'DELETE_POST', target: target.label }),
})
const { target, submitting, feedback, queryLocked, canAct } = action
const preview = shallowRef<PostRow | null>(null)
const failedThumbs = reactive(new Set<number>())
const thumbIcons = { text: Document, image: Picture, video: VideoCamera } as const

onMounted(() => void list.runQuery())
watch(auth.version, () => (preview.value = null), { flush: 'sync' })

/*
行为：判断列表行是否直接显示媒体缩略图。
实现：只对首个媒体来自同源约定地址的动态请求封面；样例模式和加载失败的行使用类型图标。
*/
function showThumb(row: PostRow): boolean {
  const first = row.media[0]
  return (
    !isDemo && !failedThumbs.has(row.id) && first !== undefined && postCoverUrl(first) !== undefined
  )
}

/*
行为：校验并提交动态组合筛选。
实现：无效条件只提示不发请求，合法条件从第一页加载。
*/
async function searchPosts(): Promise<void> {
  if (queryLocked.value) return
  filterError.value = ''
  try {
    const nextQuery = buildPostQuery(filters, 1, query.value.pageSize)
    await list.runQuery(nextQuery)
  } catch (failure) {
    filterError.value = getErrorMessage(failure)
  }
}

/*
行为：清空动态筛选并重新加载第一页。
实现：恢复表单字段后使用统一提交流程。
*/
async function resetPosts(): Promise<void> {
  if (queryLocked.value) return
  Object.assign(filters, emptyFilters)
  await searchPosts()
}

/*
行为：切换类型时清理不再适用的求助状态。
实现：服务端只对求助动态使用状态条件，其他类型下清空已选状态。
*/
function changeKind(): void {
  if (filters.kind !== 'HELP') filters.aidStatus = ''
}

/*
行为：要求管理员确认要删除的动态。
实现：显示作者、动态编号及最多 80 个字符的正文片段。
*/
function requestDelete(row: PostRow): void {
  const text = Array.from(row.text)
  const excerpt = text.slice(0, 80).join('') + (text.length > 80 ? '…' : '')
  action.open({
    id: row.id,
    label: `#${row.id} · ${row.author.nickname}`,
    excerpt: excerpt || '仅含媒体的动态',
  })
}
</script>

<template>
  <div class="page-heading">
    <div>
      <span class="eyebrow">CONTENT DIRECTORY</span>
      <h1>动态管理</h1>
      <p>按作者、日期和标签查找并管理分享内容。</p>
    </div>
    <span class="page-icon"
      ><el-icon><Document /></el-icon
    ></span>
  </div>
  <section class="filter-panel" aria-label="动态查询条件">
    <el-form
      label-position="top"
      class="post-filter-form"
      :disabled="queryLocked"
      @submit.prevent="searchPosts"
    >
      <el-form-item label="正文关键词"
        ><el-input
          v-model="filters.keyword"
          placeholder="搜索动态正文"
          clearable
          :prefix-icon="Search"
      /></el-form-item>
      <el-form-item label="作者 ID"
        ><el-input v-model="filters.authorId" placeholder="例如 2" inputmode="numeric" clearable
      /></el-form-item>
      <el-form-item label="标签"
        ><el-input v-model="filters.tag" placeholder="输入一个标签" clearable
      /></el-form-item>
      <el-form-item label="类型">
        <el-select v-model="filters.kind" placeholder="全部类型" @change="changeKind">
          <el-option
            v-for="option in POST_KIND_OPTIONS"
            :key="option.value"
            :label="option.label"
            :value="option.value"
          />
        </el-select>
      </el-form-item>
      <el-form-item label="求助状态">
        <el-select
          v-model="filters.aidStatus"
          placeholder="全部状态"
          :disabled="filters.kind !== 'HELP'"
        >
          <el-option
            v-for="option in AID_STATUS_OPTIONS"
            :key="option.value"
            :label="option.label"
            :value="option.value"
          />
        </el-select>
      </el-form-item>
      <el-form-item label="开始日期"
        ><el-date-picker
          :model-value="filters.from"
          type="date"
          value-format="YYYY-MM-DD"
          placeholder="选择开始日期"
          @update:model-value="filters.from = $event || ''"
      /></el-form-item>
      <el-form-item label="结束日期"
        ><el-date-picker
          :model-value="filters.to"
          type="date"
          value-format="YYYY-MM-DD"
          placeholder="选择结束日期"
          @update:model-value="filters.to = $event || ''"
      /></el-form-item>
      <div class="filter-bottom">
        <span>日期按北京时间计算，包含起止日。</span>
        <div class="filter-actions">
          <el-button type="primary" native-type="submit" :icon="Search">查询</el-button
          ><el-button :icon="Refresh" @click="resetPosts">重置</el-button>
        </div>
      </div>
    </el-form>
    <el-alert
      v-if="filterError"
      :title="filterError"
      class="filter-error"
      type="error"
      :closable="false"
      show-icon
    />
  </section>
  <ListPanel
    title="动态列表"
    subtitle="已发布且当前可见的动态；求助状态只适用于求助类型"
    :loading="isLoading"
    :error="error"
    :error-status="errorStatus"
    :has-result="result !== null"
    :row-count="result?.items.length || 0"
    :total="result?.total || 0"
    :page="result?.page || query.page"
    :page-size="result?.pageSize || query.pageSize"
    :locked="queryLocked"
    :action-feedback="feedback"
    @retry="!queryLocked && list.runQuery()"
    @refresh-after-action="action.retryRefresh"
    @change-page="!queryLocked && $event !== query.page && list.changePage($event)"
    @change-page-size="!queryLocked && $event !== query.pageSize && list.changePageSize($event)"
  >
    <el-table :data="result?.items" row-key="id" class="management-table">
      <el-table-column label="动态内容" min-width="330"
        ><template #default="{ row }"
          ><div class="post-cell">
            <span class="post-thumb" :class="`type-${postContentType(row)}`">
              <img
                v-if="showThumb(row)"
                :src="postCoverUrl(row.media[0])"
                alt=""
                loading="lazy"
                decoding="async"
                @error="failedThumbs.add(row.id)"
              />
              <el-icon v-else><component :is="thumbIcons[postContentType(row)]" /></el-icon>
              <span v-if="postContentType(row) === 'video'" class="thumb-badge">视频</span>
            </span>
            <div class="post-cell-body">
              <p class="post-excerpt">{{ row.text || '仅含媒体的动态' }}</p>
              <span class="media-summary"
                >#{{ row.id }} · {{ CONTENT_TYPE_LABELS[postContentType(row)]
                }}<template v-if="row.media.length">
                  · {{ row.media.length }} 个媒体</template
                ></span
              >
              <p v-if="row.appointment" class="appointment-line">
                {{ appointmentSummary(row.appointment) }}
              </p>
            </div>
          </div></template
        ></el-table-column
      >
      <el-table-column label="类型" min-width="150">
        <template #default="{ row }">
          <div class="tag-list">
            <el-tag :type="POST_KIND_TAG_TYPES[row.kind as PostKind]" effect="plain" size="small">{{
              POST_KIND_LABELS[row.kind as PostKind]
            }}</el-tag>
            <el-tag v-if="row.aidStatus" type="warning" effect="plain" size="small">{{
              AID_STATUS_LABELS[row.aidStatus as AidStatus]
            }}</el-tag>
            <el-tag
              v-if="row.appointment?.remainingCount === 0"
              type="danger"
              effect="plain"
              size="small"
              >已满</el-tag
            >
          </div>
        </template>
      </el-table-column>
      <el-table-column label="作者" min-width="130"
        ><template #default="{ row }"
          ><div class="author-cell">
            <strong>{{ row.author.nickname }}</strong><span>ID {{ row.author.id }}</span>
          </div></template
        ></el-table-column
      >
      <el-table-column label="标签" min-width="155"
        ><template #default="{ row }"
          ><div class="tag-list">
            <el-tag v-for="tag in row.tags" :key="tag" type="info" effect="plain" size="small">{{
              tag
            }}</el-tag><span v-if="!row.tags.length" class="muted">—</span>
          </div></template
        ></el-table-column
      >
      <el-table-column label="发布时间 · 北京时间" min-width="180"
        ><template #default="{ row }">{{ formatTime(row.createdAt) }}</template></el-table-column
      >
      <el-table-column label="操作" width="132">
        <template #default="{ row }">
          <el-button type="primary" link :disabled="!canAct" @click="preview = row">查看</el-button>
          <el-button type="danger" link :disabled="!canAct" @click="requestDelete(row)"
            >删除</el-button
          >
        </template>
      </el-table-column>
    </el-table>
  </ListPanel>
  <ListActionDialog
    :target="target"
    :submitting="submitting"
    title="删除动态"
    description="删除后这条动态将不再对用户可见。"
    confirm-label="确认删除"
    @cancel="action.cancel"
    @confirm="action.confirm"
  />
  <PostPreviewDialog
    v-if="preview"
    :key="preview.id"
    :post="preview"
    :demo="isDemo"
    @close="preview = null"
  />
</template>
