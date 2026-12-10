<script setup lang="ts">
import { ElDialog } from 'element-plus'

import type { ListActionTarget } from '../logic/useListAction'

defineProps<{
  target: ListActionTarget | null
  title: string
  description: string
  confirmLabel: string
  submitting: boolean
  /** 破坏性操作使用 danger，恢复等操作使用 primary。 */
  confirmType?: 'danger' | 'primary'
}>()

defineEmits<{ cancel: []; confirm: [] }>()
</script>

<template>
  <el-dialog
    :model-value="target !== null"
    :title="title"
    width="min(440px, calc(100vw - 36px))"
    :show-close="!submitting"
    :close-on-press-escape="!submitting"
    :close-on-click-modal="false"
    @update:model-value="!$event && $emit('cancel')"
  >
    <slot>
      <div v-if="target" class="action-target">
        <strong>{{ target.label }}</strong>
        <p v-if="target.excerpt">{{ target.excerpt }}</p>
      </div>
      <p class="action-description">{{ description }}</p>
    </slot>
    <template #footer>
      <el-button :disabled="submitting" @click="$emit('cancel')">取消</el-button>
      <el-button
        :type="confirmType || 'danger'"
        :disabled="submitting"
        :loading="submitting"
        @click="$emit('confirm')"
      >
        {{ confirmLabel }}
      </el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.action-target {
  padding: 12px;
  border-radius: 6px;
  background: var(--el-fill-color-light);
  overflow-wrap: anywhere;
}
.action-target p,
.action-description {
  margin: 10px 0 0;
}
.action-target p {
  white-space: pre-wrap;
}
</style>
