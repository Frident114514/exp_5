<script setup lang="ts">
import { Refresh, TrendCharts } from '@element-plus/icons-vue'
import { computed, onMounted, ref, watch } from 'vue'

import { api, auth, operationLog } from '../../../app/services'
import ListActionDialog from '../../../common/components/ListActionDialog.vue'
import { getErrorMessage } from '../../../common/data/http'
import type { BlockedHotTerm, HotSearchItem } from '../../../common/data/models'
import { formatTime } from '../../../common/logic/query'
import { useListAction } from '../../../common/logic/useListAction'
import { useHotSearch, validateBlockReason } from '../logic/hotSearch'

const reason = ref('')
const reasonError = ref('')
const mode = ref<'block' | 'restore'>('block')
const selected = ref<HotSearchItem | BlockedHotTerm | null>(null)
const { hot, blocked, loading, hotError, blockedError, forbidden, reload } = useHotSearch(
  api.getHotSearches,
  api.listBlockedHotTerms,
  auth.version,
)
const anyError = computed(() => hotError.value || blockedError.value)
const dialog = computed(() =>
  mode.value === 'block'
    ? {
        title: '屏蔽热搜词',
        confirm: '确认屏蔽',
        success: '热搜词已屏蔽',
        description: '屏蔽后该词立即从用户端的热搜榜移除，用户仍可搜索到相关内容。',
      }
    : {
        title: '恢复热搜词',
        confirm: '确认恢复',
        success: '热搜词已恢复',
        description: '恢复后，若仍在统计期内，该词会带着原有的搜索次数重新参与排名。',
      },
)
const action = useListAction({
  write: writeTerm,
  refresh: reload,
  successMessage: () => dialog.value.success,
  loading: loading,
  listError: anyError,
  sessionVersion: auth.version,
  keepOpenOnError: (failure) => failure.status === 400,
  onSaved: () => {
    operationLog.record({
      action: mode.value === 'block' ? 'BLOCK_HOT_TERM' : 'RESTORE_HOT_TERM',
      target: String(selected.value?.term),
    })
  },
})
const { target, submitting, feedback, canAct, queryLocked } = action

onMounted(() => void reload())
watch(auth.version, () => (selected.value = null), { flush: 'sync' })

/*
行为：打开某个热搜词的屏蔽确认。
实现：保留榜单中的词条，原因每次从空白开始填写。
*/
function requestBlock(item: HotSearchItem): void {
  if (!canAct.value) return
  mode.value = 'block'
  selected.value = item
  reason.value = ''
  reasonError.value = ''
  action.open({ id: item.rank, label: item.term })
}

/*
行为：打开某个已屏蔽词的恢复确认。
实现：提交时使用后端规范化后的词条。
*/
function requestRestore(item: BlockedHotTerm): void {
  if (!canAct.value) return
  mode.value = 'restore'
  selected.value = item
  reasonError.value = ''
  action.open({ id: item.blockedBy, label: item.term })
}

/*
行为：校验屏蔽原因后提交一次操作。
实现：恢复操作不需要原因；屏蔽原因不合法时保留确认框和已填内容。
*/
function submit(): void {
  if (submitting.value || !target.value) return
  reasonError.value = ''
  if (mode.value === 'block') {
    try {
      reason.value = validateBlockReason(reason.value)
    } catch (failure) {
      reasonError.value = getErrorMessage(failure)
      return
    }
  }
  void action.confirm()
}

/*
行为：向服务端提交屏蔽或恢复。
实现：恢复时提交规范化词条；两种操作都明确带上 blocked。
*/
async function writeTerm(
  _id: number,
  signal: InstanceType<typeof globalThis.AbortSignal>,
): Promise<void> {
  const current = selected.value
  if (!current) return
  if (mode.value === 'restore' && 'normalizedTerm' in current) {
    await api.setHotTermBlocked(current.normalizedTerm, false, '', signal)
    return
  }
  await api.setHotTermBlocked(current.term, true, reason.value, signal)
}
</script>

<template>
  <div class="page-heading">
    <div>
      <span class="eyebrow">TRENDING SEARCHES</span>
      <h1>热搜管理</h1>
      <p>查看用户端的热搜榜，屏蔽不合适的词条或恢复已屏蔽的词条。</p>
    </div>
    <div class="heading-actions">
      <el-button :icon="Refresh" :loading="loading" @click="reload">刷新</el-button>
      <span class="page-icon"
        ><el-icon><TrendCharts /></el-icon
      ></span>
    </div>
  </div>

  <div class="hot-layout">
    <section class="list-panel hot-panel" :aria-busy="loading">
      <header class="hot-heading">
        <div>
          <h2>当前热搜</h2>
          <p v-if="hot">{{ hot.windowStartDate }} 至 {{ hot.windowEndDate }}（北京时间）</p>
          <p v-else>北京时间自然周，每个账号对同一词每周计一次热度</p>
        </div>
        <span v-if="hot" class="record-count">{{ hot.items.length }} 个词条</span>
      </header>
      <div v-if="feedback" class="query-feedback">
        <el-alert :title="feedback.message" :type="feedback.type" :closable="false" show-icon />
        <el-button
          v-if="feedback.recovery && !forbidden"
          :disabled="loading"
          @click="action.retryRefresh"
          >刷新列表</el-button
        >
      </div>
      <div v-if="hotError" class="query-feedback" role="alert">
        <el-alert :title="hotError" type="error" :closable="false" show-icon />
        <el-button :disabled="loading || queryLocked" @click="reload">重试</el-button>
      </div>
      <div v-loading="loading && !hot" class="hot-body">
        <ol v-if="hot?.items.length" class="hot-list">
          <li v-for="item in hot.items" :key="item.term">
            <span class="hot-rank" :class="{ top: item.rank <= 3 }">{{ item.rank }}</span>
            <div class="hot-term">
              <strong>{{ item.term }}</strong>
              <small>最近搜索 {{ formatTime(item.lastSearchedAt) }}</small>
            </div>
            <span class="hot-count">{{ item.heatCount }} 次</span>
            <el-button
              link
              type="danger"
              :disabled="!canAct || forbidden"
              @click="requestBlock(item)"
              >屏蔽</el-button
            >
          </li>
        </ol>
        <el-empty v-else-if="!loading && !hotError" description="暂无热搜" :image-size="90" />
      </div>
    </section>

    <section class="list-panel hot-panel blocked-panel" :aria-busy="loading">
      <header class="hot-heading">
        <div>
          <h2>已屏蔽词条</h2>
          <p>被屏蔽的词不会出现在用户端的热搜榜</p>
        </div>
        <span v-if="blocked" class="record-count">{{ blocked.length }} 个</span>
      </header>
      <div v-if="blockedError" class="query-feedback" role="alert">
        <el-alert :title="blockedError" type="error" :closable="false" show-icon />
        <el-button :disabled="loading || queryLocked" @click="reload">重试</el-button>
      </div>
      <div v-loading="loading && !blocked" class="hot-body">
        <ul v-if="blocked?.length" class="blocked-list">
          <li v-for="item in blocked" :key="item.normalizedTerm">
            <div class="hot-term">
              <strong>{{ item.term }}</strong>
              <small>原因：{{ item.reason || '未填写' }}</small>
              <small> 管理员 #{{ item.blockedBy }} · {{ formatTime(item.createdAt) }} </small>
            </div>
            <el-button
              link
              type="primary"
              :disabled="!canAct || forbidden"
              @click="requestRestore(item)"
              >恢复</el-button
            >
          </li>
        </ul>
        <el-empty
          v-else-if="!loading && !blockedError"
          description="还没有屏蔽过热搜词"
          :image-size="90"
        />
      </div>
    </section>
  </div>

  <ListActionDialog
    v-if="target && selected"
    :target="target"
    :title="dialog.title"
    :description="dialog.description"
    :confirm-label="dialog.confirm"
    :confirm-type="mode === 'block' ? 'danger' : 'primary'"
    :submitting="submitting"
    @cancel="action.cancel"
    @confirm="submit"
  >
    <p class="hot-dialog-description">{{ dialog.description }}</p>
    <el-form
      v-if="mode === 'block'"
      label-position="top"
      :disabled="submitting"
      @submit.prevent="submit"
    >
      <el-form-item label="屏蔽原因" :error="reasonError">
        <el-input
          v-model="reason"
          placeholder="例如：广告引流"
          :maxlength="100"
          @input="reasonError = ''"
          @keydown.enter.prevent="submit"
        />
      </el-form-item>
    </el-form>
    <div v-if="feedback && feedback.type === 'error'" class="hot-dialog-error">
      <el-alert :title="feedback.message" type="error" :closable="false" show-icon />
    </div>
  </ListActionDialog>
</template>

<style scoped>
.hot-layout {
  display: grid;
  grid-template-columns: minmax(0, 1.4fr) minmax(300px, 1fr);
  gap: 20px;
  align-items: start;
}
.hot-panel {
  min-width: 0;
}
.hot-heading {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 14px;
  padding: 20px 22px 14px;
}
.hot-heading h2 {
  font-size: 15px;
  font-weight: 600;
}
.hot-heading p {
  margin-top: 6px;
  color: var(--el-text-color-secondary);
  font-size: 12px;
}
.hot-body {
  min-height: 220px;
  padding: 0 12px 12px;
}
.hot-list,
.blocked-list {
  margin: 0;
  padding: 0;
  list-style: none;
}
.hot-list li,
.blocked-list li {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 12px 10px;
  border-top: 1px solid var(--el-border-color-lighter);
}
.hot-rank {
  flex-shrink: 0;
  width: 24px;
  color: var(--el-text-color-secondary);
  font-size: 13px;
  font-weight: 600;
  text-align: center;
}
.hot-rank.top {
  color: var(--el-color-warning);
}
.hot-term {
  flex: 1;
  min-width: 0;
}
.hot-term strong,
.hot-term small {
  display: block;
}
.hot-term strong {
  color: var(--el-text-color-primary);
  font-size: 13px;
  font-weight: 500;
  overflow-wrap: anywhere;
}
.hot-term small {
  margin-top: 3px;
  color: var(--el-text-color-secondary);
  font-size: 11px;
}
.hot-count {
  flex-shrink: 0;
  color: var(--el-text-color-secondary);
  font-size: 12px;
}
.hot-list .el-button,
.blocked-list .el-button {
  flex-shrink: 0;
  margin-left: 0;
}
.blocked-list li {
  align-items: flex-start;
}
.hot-dialog-error {
  margin-top: 14px;
}
.hot-dialog-description {
  margin: 0 0 16px;
  color: var(--el-text-color-regular);
  line-height: 1.7;
}
.blocked-list {
  max-height: 560px;
  overflow-y: auto;
}
@media (max-width: 1100px) {
  .hot-layout {
    grid-template-columns: minmax(0, 1fr);
  }
}
</style>
