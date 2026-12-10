// ECharts 的创建、自适应和销毁。按需引入用到的图表和组件，打包体积比整个引入 echarts 小一半左右
import { onBeforeUnmount, onMounted, shallowRef } from 'vue'
import * as echarts from 'echarts/core'
import { CandlestickChart, LineChart, BarChart } from 'echarts/charts'
import { GridComponent, TooltipComponent, LegendComponent, DataZoomComponent, MarkLineComponent } from 'echarts/components'
import { CanvasRenderer } from 'echarts/renderers'

echarts.use([CandlestickChart, LineChart, BarChart, GridComponent, TooltipComponent, LegendComponent,
  DataZoomComponent, MarkLineComponent, CanvasRenderer])

export const UP = '#cf222e'
export const DOWN = '#1a7f37'

export function useChart(elRef) {
  // shallowRef：ECharts 实例内部对象很大，不需要 Vue 深度响应式代理（代理还会拖慢渲染）
  const chart = shallowRef(null)
  const onResize = () => chart.value?.resize()
  onMounted(() => {
    chart.value = echarts.init(elRef.value)
    window.addEventListener('resize', onResize)
  })
  onBeforeUnmount(() => {
    window.removeEventListener('resize', onResize)
    chart.value?.dispose()   // 不销毁的话，切换页面后实例和事件监听一直留在内存里
  })
  return chart
}

/** 简单移动平均，前 n-1 天没有值 */
export function sma(values, n) {
  const out = []
  let sum = 0
  values.forEach((v, i) => {
    sum += v
    if (i >= n) sum -= values[i - n]
    out.push(i >= n - 1 ? +(sum / n).toFixed(2) : null)
  })
  return out
}
