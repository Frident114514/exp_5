<script setup lang="ts">
import { ElRadioButton, ElRadioGroup } from 'element-plus'
import { onMounted, onScopeDispose, ref, shallowRef, watch } from 'vue'

import { api, auth } from '../../../app/services'
import ListPanel from '../../../common/components/ListPanel.vue'
import { getErrorMessage } from '../../../common/data/http'
import type { CampusRankQuery, CampusRankRow, WeeklyRanking } from '../../../common/data/models'
import { usePagedQuery } from '../../../common/logic/usePagedQuery'

const { query, result, isLoading, error, errorStatus, runQuery, changePage, changePageSize } =
  usePagedQuery<CampusRankRow, CampusRankQuery>(
    { type: 'DISH', direction: 'RED', page: 1, pageSize: 10 },
    api.listCampusRanks,
    auth.version,
  )

/** 行为：切换月榜并回到第一页。实现：清除上一组结果后查询新条件。 */
function selectBoard(change: Partial<Pick<CampusRankQuery, 'type' | 'direction'>>): void {
  result.value = null
  void runQuery({ ...query.value, ...change, page: 1 })
}

const weekly = shallowRef<WeeklyRanking | null>(null)
const weeklyError = ref('')
const weeklyLoading = ref(false)
let request: InstanceType<typeof globalThis.AbortController> | undefined
/** 行为：独立刷新周榜。实现：取消旧请求，在本区域显示加载与失败状态。 */
async function loadWeekly(): Promise<void> {
  request?.abort()
  const current = new globalThis.AbortController()
  request = current
  weeklyLoading.value = true
  weeklyError.value = ''
  weekly.value = null
  try {
    const data = await api.getWeeklyRanking(current.signal)
    if (!current.signal.aborted) weekly.value = data
  } catch (failure) {
    if (!current.signal.aborted) weeklyError.value = getErrorMessage(failure)
  } finally {
    if (request === current) weeklyLoading.value = false
  }
}
watch(
  auth.version,
  () => {
    request?.abort()
    weekly.value = null
  },
  { flush: 'sync' },
)
onScopeDispose(() => request?.abort())
onMounted(() => {
  void runQuery()
  void loadWeekly()
})
</script>

<template>
  <div class="page-heading">
    <div>
      <h1>校园榜单</h1>
      <p>查看菜品、老师的本月评价排名和本周热门动态。</p>
    </div>
  </div>
  <ListPanel
    title="菜品与老师月榜"
    subtitle="按北京时间自然月统计，至少 5 名不同用户评分后入榜。"
    :loading="isLoading"
    :error="error"
    :error-status="errorStatus"
    :has-result="result !== null"
    :row-count="result?.items.length ?? 0"
    :total="result?.total ?? 0"
    :page="result?.page ?? query.page"
    :page-size="result?.pageSize ?? query.pageSize"
    empty-text="本月暂无符合条件的条目"
    @retry="runQuery()"
    @change-page="$event !== query.page && changePage($event)"
    @change-page-size="$event !== query.pageSize && changePageSize($event)"
  >
    <template #toolbar
      ><div class="ranking-filters">
        <ElRadioGroup
          :model-value="query.type"
          aria-label="条目类型"
          @change="selectBoard({ type: $event === 'TEACHER' ? 'TEACHER' : 'DISH' })"
        >
          <ElRadioButton value="DISH">菜品</ElRadioButton
          ><ElRadioButton value="TEACHER">老师</ElRadioButton>
        </ElRadioGroup>
        <ElRadioGroup
          :model-value="query.direction"
          aria-label="榜单方向"
          @change="selectBoard({ direction: $event === 'BLACK' ? 'BLACK' : 'RED' })"
        >
          <ElRadioButton value="RED">红榜</ElRadioButton
          ><ElRadioButton value="BLACK">黑榜</ElRadioButton>
        </ElRadioGroup>
        <el-button :disabled="isLoading" @click="runQuery()">刷新月榜</el-button>
      </div></template
    >
    <el-table :data="result?.items" row-key="entityId" class="management-table">
      <el-table-column prop="rank" label="名次" width="80" />
      <el-table-column prop="name" label="条目" min-width="160" />
      <el-table-column prop="contributionAverage" label="综合贡献均值" min-width="120" />
      <el-table-column prop="ratingAverage" label="本月平均评分" min-width="120" />
      <el-table-column prop="ratingCount" label="评分人数" min-width="100" />
    </el-table>
  </ListPanel>
  <section class="list-panel weekly-board" :aria-busy="weeklyLoading">
    <header class="panel-heading">
      <div>
        <h2>本周热门动态</h2>
        <p v-if="weekly">
          {{ weekly.weekStart }} 00:00 至 {{ weekly.weekEnd }} 00:00（北京时间，截止时刻不计入）
        </p>
        <p v-else>北京时间自然周 · 最多 10 条</p>
      </div>
      <el-button :disabled="weeklyLoading" @click="loadWeekly">{{
        weeklyError ? '重试周榜' : '刷新周榜'
      }}</el-button>
    </header>
    <div v-if="weeklyError" class="query-feedback" role="alert">
      <el-alert :title="weeklyError" type="error" :closable="false" show-icon />
    </div>
    <div
      v-else-if="weeklyLoading"
      v-loading="true"
      class="table-placeholder"
      element-loading-text="正在读取周榜…"
    ></div>
    <el-table
      v-else-if="weekly?.items.length"
      :data="weekly.items"
      row-key="postId"
      class="management-table"
    >
      <el-table-column prop="rank" label="名次" width="80" /><el-table-column
        prop="postId"
        label="动态编号"
      /><el-table-column prop="score" label="本周热度" />
    </el-table>
    <el-empty v-else-if="weekly" description="本周暂无热门动态" :image-size="80" />
  </section>
</template>
<style scoped>
.ranking-filters {
  display: flex;
  flex-wrap: wrap;
  gap: 12px;
  align-items: center;
}
.weekly-board {
  margin-top: 20px;
}
</style>
