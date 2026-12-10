<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { api, token } from '../api/http'
import { useChart } from '../chart'

const strategies = ref([])
const stocks = ref([])
const form = ref({ strategy: 'ma_cross', symbols: ['AAPL', 'MSFT'], start: '2018-01-02', end: '', params: {} })
const tasks = ref([])
const current = ref(null)
const error = ref('')
const submitting = ref(false)
const chartEl = ref(null)
const chart = useChart(chartEl)
let timer = null

const strategy = computed(() => strategies.value.find((s) => s.name === form.value.strategy))
const pct = (v, d = 2) => (v == null ? '-' : `${(v * 100).toFixed(d)}%`)

watch(strategy, (s) => { if (s) form.value.params = { ...s.defaultParams } })

async function loadTasks() {
  if (!token.value) { tasks.value = []; return }
  try {
    tasks.value = await api('/api/backtests?limit=20')
  } catch (e) {
    error.value = e.message
  }
}

async function submit() {
  error.value = ''
  submitting.value = true
  try {
    const body = { ...form.value, end: form.value.end || new Date().toISOString().slice(0, 10) }
    // 幂等键：网络超时后用户再点一次不会提交两个任务（同一个键返回原任务）
    const key = crypto.randomUUID()
    const t = await api('/api/backtests', { method: 'POST', body, headers: { 'Idempotency-Key': key } })
    await loadTasks()
    open(t.taskId)
  } catch (e) {
    error.value = e.message
  } finally {
    submitting.value = false
  }
}

// 回测是异步的：提交后轮询任务状态，完成后再画图（任务一般一两秒就完成）
async function open(id) {
  clearTimeout(timer)
  try {
    const t = await api(`/api/backtests/${id}?curve=true`)
    current.value = t
    if (t.status === 'PENDING' || t.status === 'RUNNING') {
      timer = setTimeout(() => open(id), 1000)
    } else {
      loadTasks()
      if (t.report) draw(t.report)
    }
  } catch (e) {
    error.value = e.message
  }
}

async function draw(r) {
  // 图表容器在没有报告时是隐藏的（v-show），ECharts 初始化时量到的宽度是 0；等 DOM 显示出来后重新量一次
  await nextTick()
  chart.value.resize()
  const c = r.equityCurve
  chart.value.setOption({
    animation: false,
    tooltip: { trigger: 'axis', valueFormatter: (v) => v?.toFixed(0) },
    legend: { data: ['策略净值', '基准（等权买入持有）'] },
    grid: { left: 70, right: 16, top: 50, bottom: 50 },
    xAxis: { type: 'category', data: c.map((p) => p[0]) },
    yAxis: { scale: true },
    dataZoom: [{ type: 'inside' }, { bottom: 6, height: 18 }],
    series: [
      { name: '策略净值', type: 'line', data: c.map((p) => p[1]), showSymbol: false,
        markLine: r.maxDdPeak ? { symbol: 'none', label: { formatter: '{b}' }, lineStyle: { type: 'dashed', color: '#999' },
          data: [{ name: '最大回撤起点', xAxis: r.maxDdPeak }, { name: '谷底', xAxis: r.maxDdTrough }] } : undefined },
      { name: '基准（等权买入持有）', type: 'line', data: c.map((p) => p[2]), showSymbol: false, lineStyle: { type: 'dotted' } },
    ],
  }, true)
}

onMounted(async () => {
  try {
    ;[strategies.value, stocks.value] = await Promise.all([api('/api/backtests/strategies'), api('/api/stocks')])
  } catch (e) {
    error.value = e.message
  }
  loadTasks()
})
onBeforeUnmount(() => clearTimeout(timer))
watch(token, loadTasks)
</script>

<template>
  <div class="card">
    <h3>提交回测</h3>
    <div class="form">
      <label>策略
        <select v-model="form.strategy">
          <option v-for="s in strategies" :key="s.name" :value="s.name">{{ s.name }}</option>
        </select>
      </label>
      <label v-for="(v, k) in form.params" :key="k">{{ k }}
        <input v-model.number="form.params[k]" type="number" step="any" style="width: 70px" />
      </label>
      <label>开始 <input v-model="form.start" type="date" /></label>
      <label>结束（空 = 今天）<input v-model="form.end" type="date" /></label>
      <label>股票（按住 Ctrl 多选）
        <select v-model="form.symbols" multiple size="4" style="min-width: 120px">
          <option v-for="s in stocks" :key="s.symbol" :value="s.symbol">{{ s.symbol }}</option>
        </select>
      </label>
      <button :disabled="!token || submitting || !form.symbols.length" @click="submit">提交</button>
    </div>
    <div class="muted" style="font-size: 12px; margin-top: 6px">{{ strategy?.description }}。初始资金 10 万，手续费和滑点各万分之五。{{ token ? '' : '需要登录。' }}</div>
    <div v-if="error" class="error">{{ error }}</div>
  </div>

  <div class="row">
    <div class="card" style="flex: 3; min-width: 560px">
      <h3>报告 <span v-if="current" class="muted" style="font-weight: normal">{{ current.strategy }} · {{ current.symbols.join(', ') }} · {{ current.status }}</span></h3>
      <div v-if="!current" class="muted">提交或在右侧选择一个任务</div>
      <div v-else-if="current.status !== 'SUCCESS'" class="muted">{{ current.status }} {{ current.errorMsg || '' }}</div>
      <template v-if="current?.report">
        <div class="metrics">
          <div class="metric"><div class="label">总收益</div><div class="value" :class="current.report.totalReturn >= 0 ? 'up' : 'down'">{{ pct(current.report.totalReturn) }}</div></div>
          <div class="metric"><div class="label">年化收益</div><div class="value">{{ pct(current.report.annualReturn) }}</div></div>
          <div class="metric"><div class="label">最大回撤</div><div class="value">{{ pct(current.report.maxDrawdown) }}</div></div>
          <div class="metric"><div class="label">夏普比率</div><div class="value">{{ current.report.sharpe }}</div></div>
          <div class="metric"><div class="label">交易次数 / 胜率</div><div class="value">{{ current.report.tradeCount }} / {{ pct(current.report.winRate, 0) }}</div></div>
          <div class="metric"><div class="label">基准收益 / 回撤</div><div class="value">{{ pct(current.report.benchmarkReturn, 0) }} / {{ pct(current.report.benchmarkMaxDd, 0) }}</div></div>
        </div>
      </template>
      <div v-show="current?.report" ref="chartEl" style="height: 360px"></div>
      <div v-if="current?.report" class="muted" style="font-size: 12px">{{ current.report.disclaimer }}</div>
    </div>
    <div class="card" style="flex: 2; min-width: 320px">
      <h3>我的回测</h3>
      <div v-if="!token" class="muted">登录后可用</div>
      <table v-else>
        <tr><th>策略</th><th>股票</th><th>状态</th><th>提交时间</th></tr>
        <tr v-for="t in tasks" :key="t.taskId" class="clickable" @click="open(t.taskId)">
          <td>{{ t.strategy }}</td><td :title="t.symbols.join(', ')">{{ t.symbols.slice(0, 3).join(',') }}{{ t.symbols.length > 3 ? '…' : '' }}</td>
          <td>{{ t.status }}</td><td>{{ t.createdAt?.slice(5, 16).replace('T', ' ') }}</td>
        </tr>
      </table>
    </div>
  </div>
</template>
