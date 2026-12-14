<script setup lang="ts">
import { Refresh, Search, User } from '@element-plus/icons-vue'
import {
  ElDescriptions,
  ElDescriptionsItem,
  ElDialog,
  ElRadioButton,
  ElRadioGroup,
} from 'element-plus'
import { computed, onMounted, ref, shallowRef, watch } from 'vue'

import { api, auth, operationLog } from '../../../app/services'
import ListActionDialog from '../../../common/components/ListActionDialog.vue'
import ListPanel from '../../../common/components/ListPanel.vue'
import type { UserQuery, UserRow } from '../../../common/data/models'
import { buildUserQuery, formatTime } from '../../../common/logic/query'
import { useListAction } from '../../../common/logic/useListAction'
import { usePagedQuery } from '../../../common/logic/usePagedQuery'

const keyword = ref('')
const statusTab = ref<'ALL' | UserRow['status']>('ALL')
const detail = shallowRef<UserRow | null>(null)
const list = usePagedQuery<UserRow, UserQuery>(buildUserQuery(''), api.listUsers, auth.version)
const { query, result, isLoading, error, errorStatus } = list
const pageRows = computed(() => result.value?.items ?? [])
const visibleRows = computed(() =>
  pageRows.value.filter((row) => statusTab.value === 'ALL' || row.status === statusTab.value),
)
const disabledOnPage = computed(
  () => pageRows.value.filter((row) => row.status === 'DISABLED').length,
)
const activeOnPage = computed(() => pageRows.value.length - disabledOnPage.value)
const action = useListAction({
  successMessage: '用户已禁用',
  write: api.disableUser,
  refresh: list.runQuery,
  loading: isLoading,
  listError: error,
  sessionVersion: auth.version,
  onSaved: (target) => operationLog.record({ action: 'DISABLE_USER', target: target.label }),
})
const { target, submitting, feedback, queryLocked, canAct } = action

onMounted(() => void list.runQuery())
watch(auth.version, () => (detail.value = null), { flush: 'sync' })

/*
行为：应用关键词草稿并从第一页查询用户。
实现：构造已提交条件，沿用用户选择的每页条数。
*/
async function searchUsers(): Promise<void> {
  if (queryLocked.value) return
  await list.runQuery(buildUserQuery(keyword.value, 1, query.value.pageSize))
}

/*
行为：清除关键词并重新加载第一页。
实现：重置表单后沿用同一个查询入口。
*/
async function resetUsers(): Promise<void> {
  if (queryLocked.value) return
  keyword.value = ''
  await searchUsers()
}

/*
行为：要求管理员确认要禁用的账号。
实现：只从正常普通用户行打开弹窗，显示账号和昵称供核对。
*/
function requestDisable(row: UserRow): void {
  if (row.role !== 'USER' || row.status !== 'ACTIVE') return
  action.open({ id: row.id, label: `${row.nickname}（${row.account}）` })
}

/*
行为：在行内打开用户资料。
实现：展示列表已返回的字段，不发起额外请求。
*/
function showDetail(row: UserRow): void {
  detail.value = row
}
</script>

<template>
  <div class="page-heading">
    <div>
      <span class="eyebrow">USER DIRECTORY</span>
      <h1>用户管理</h1>
      <p>查询用户资料，查看状态并禁用普通用户。</p>
    </div>
    <span class="page-icon"
      ><el-icon><User /></el-icon
    ></span>
  </div>
  <section class="filter-panel" aria-label="用户查询条件">
    <el-form
      label-position="left"
      class="user-filter-form"
      :disabled="queryLocked"
      @submit.prevent="searchUsers"
    >
      <el-form-item label="关键词">
        <el-input v-model="keyword" placeholder="输入账号或昵称" clearable :prefix-icon="Search" />
      </el-form-item>
      <div class="filter-actions">
        <el-button type="primary" native-type="submit" :icon="Search">查询</el-button
        ><el-button :icon="Refresh" @click="resetUsers">重置</el-button>
      </div>
    </el-form>
  </section>
  <div class="list-toolbar">
    <el-radio-group v-model="statusTab" size="small" aria-label="用户状态">
      <el-radio-button value="ALL">全部</el-radio-button>
      <el-radio-button value="ACTIVE">正常 {{ activeOnPage }}</el-radio-button>
      <el-radio-button value="DISABLED">已禁用 {{ disabledOnPage }}</el-radio-button>
    </el-radio-group>
    <span class="toolbar-note">正常与已禁用的数量及筛选仅针对当前页。</span>
  </div>
  <ListPanel
    title="用户列表"
    subtitle="账号资料与访问角色"
    :empty-text="
      statusTab === 'ALL' ? '' : `当前页没有${statusTab === 'ACTIVE' ? '正常' : '已禁用'}的用户`
    "
    :loading="isLoading"
    :error="error"
    :error-status="errorStatus"
    :has-result="result !== null"
    :row-count="visibleRows.length"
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
    <el-table :data="visibleRows" row-key="id" class="management-table">
      <el-table-column label="用户" min-width="180"
        ><template #default="{ row }"
          ><div class="person-cell">
            <span class="table-avatar">{{ row.nickname.slice(0, 1) }}</span>
            <div>
              <strong>{{ row.nickname }}</strong><span>{{ row.account }} · ID {{ row.id }}</span>
            </div>
          </div></template
        ></el-table-column
      >
      <el-table-column label="角色" width="130"
        ><template #default="{ row }"
          ><el-tag :type="row.role === 'ADMIN' ? 'success' : 'info'" effect="plain">{{
            row.role === 'ADMIN' ? '管理员' : '普通用户'
          }}</el-tag></template
        ></el-table-column
      >
      <el-table-column label="状态" width="120"
        ><template #default="{ row }"
          ><span class="user-status" :class="{ disabled: row.status === 'DISABLED' }"
            ><i></i>{{ row.status === 'ACTIVE' ? '正常' : '已禁用' }}</span
          ></template
        ></el-table-column
      >
      <el-table-column label="注册时间 · 北京时间" min-width="180"
        ><template #default="{ row }">{{ formatTime(row.createdAt) }}</template></el-table-column
      >
      <el-table-column label="操作" width="132">
        <template #default="{ row }">
          <el-button type="primary" link @click="showDetail(row)">查看</el-button>
          <el-button
            v-if="row.role === 'USER' && row.status === 'ACTIVE'"
            type="danger"
            link
            :disabled="!canAct"
            @click="requestDisable(row)"
            >禁用</el-button
          >
        </template>
      </el-table-column>
    </el-table>
  </ListPanel>
  <el-dialog
    :model-value="detail !== null"
    title="用户详情"
    width="min(520px, calc(100vw - 36px))"
    @update:model-value="!$event && (detail = null)"
  >
    <ElDescriptions v-if="detail" :column="1" border>
      <ElDescriptionsItem label="ID">{{ detail.id }}</ElDescriptionsItem>
      <ElDescriptionsItem label="账号">{{ detail.account }}</ElDescriptionsItem>
      <ElDescriptionsItem label="昵称">{{ detail.nickname }}</ElDescriptionsItem>
      <ElDescriptionsItem label="角色">{{
        detail.role === 'ADMIN' ? '管理员' : '普通用户'
      }}</ElDescriptionsItem>
      <ElDescriptionsItem label="状态">{{
        detail.status === 'ACTIVE' ? '正常' : '已禁用'
      }}</ElDescriptionsItem>
      <ElDescriptionsItem label="注册时间"
        >{{ formatTime(detail.createdAt) }}（北京时间）</ElDescriptionsItem
      >
    </ElDescriptions>
    <template #footer>
      <el-button @click="detail = null">关闭</el-button>
    </template>
  </el-dialog>
  <ListActionDialog
    :target="target"
    :submitting="submitting"
    title="禁用用户"
    description="禁用后该用户无法登录，其动态和评论将隐藏，评分将被移除。"
    confirm-label="确认禁用"
    @cancel="action.cancel"
    @confirm="action.confirm"
  />
</template>
