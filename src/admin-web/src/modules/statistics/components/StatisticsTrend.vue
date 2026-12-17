<script setup lang="ts">
import { LineChart } from 'echarts/charts'
import type { LineSeriesOption } from 'echarts/charts'
import { GridComponent, LegendComponent, TooltipComponent } from 'echarts/components'
import type {
  GridComponentOption,
  LegendComponentOption,
  TooltipComponentOption,
} from 'echarts/components'
import { init, use } from 'echarts/core'
import type { ComposeOption, EChartsType } from 'echarts/core'
import { CanvasRenderer } from 'echarts/renderers'
import { onBeforeUnmount, onMounted, useTemplateRef, watch } from 'vue'

import type { StatisticsDay } from '../../../common/data/models'

use([LineChart, GridComponent, LegendComponent, TooltipComponent, CanvasRenderer])
const props = withDefaults(defineProps<{ daily: StatisticsDay[]; height?: number }>(), {
  height: 330,
})
const host = useTemplateRef('trend')
let chart: EChartsType | undefined
let observer: InstanceType<typeof globalThis.ResizeObserver> | undefined

/*
行为：绘制三个每日序列。
实现：把空活跃数据保留为断点，不在历史未知日期之间连线。
*/
function renderTrend(): void {
  const showSymbol = props.daily.length === 1
  const option: ComposeOption<
    LineSeriesOption | GridComponentOption | LegendComponentOption | TooltipComponentOption
  > = {
    backgroundColor: 'transparent',
    color: ['#80cfb4', '#f5bb77', '#94baff'],
    grid: { top: 55, right: 22, bottom: 38, left: 42 },
    legend: { type: 'scroll', top: 6 },
    tooltip: { trigger: 'axis', confine: true },
    xAxis: { type: 'category', boundaryGap: false, data: props.daily.map((item) => item.date) },
    yAxis: { type: 'value', min: 0, minInterval: 1 },
    series: [
      {
        name: '新增用户',
        type: 'line',
        showSymbol,
        data: props.daily.map((item) => item.newUsers),
      },
      {
        name: '发布动态',
        type: 'line',
        showSymbol,
        data: props.daily.map((item) => item.newPosts),
      },
      {
        name: '每日活跃用户',
        type: 'line',
        showSymbol:
          showSymbol || props.daily.filter((item) => item.activeUsers !== null).length === 1,
        connectNulls: false,
        data: props.daily.map((item) => item.activeUsers),
      },
    ],
  }
  chart?.setOption(option)
}

onMounted(() => {
  if (!host.value) return
  // 没有 Canvas 上下文的环境（如不绘制图形的测试环境）只保留说明文字。
  if (!globalThis.document.createElement('canvas').getContext('2d')) return
  chart = init(host.value, 'dark')
  renderTrend()
  observer = new globalThis.ResizeObserver(() => chart?.resize())
  observer.observe(host.value)
})
watch(() => props.daily, renderTrend)
onBeforeUnmount(() => {
  observer?.disconnect()
  chart?.dispose()
})
</script>

<template>
  <div
    ref="trend"
    class="statistics-trend"
    :style="{ height: `${height}px` }"
    role="img"
    aria-label="按日新增用户、发布动态与每日活跃用户趋势"
  />
</template>

<style scoped>
.statistics-trend {
  width: 100%;
  height: 330px;
}
</style>
