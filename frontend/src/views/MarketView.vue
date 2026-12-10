<script setup>
import { onMounted, ref, watch } from 'vue'
import { api, token } from '../api/http'
import { useChart, sma, UP, DOWN } from '../chart'

const stocks = ref([])
const symbol = ref('AAPL')
const rank = ref(null)
const metric = ref('change')
const order = ref('desc')
const watchlist = ref([])
const error = ref('')
const watchError = ref('')
const chartEl = ref(null)
const chart = useChart(chartEl)

const pct = (v) => (v == null ? '-' : `${v > 0 ? '+' : ''}${Number(v).toFixed(2)}%`)
const cls = (v) => (v > 0 ? 'up' : v < 0 ? 'down' : '')

async function loadKline() {
  error.value = ''
  try {
    const start = new Date(Date.now() - 400 * 86400000).toISOString().slice(0, 10)
    const page = await api(`/api/stocks/${symbol.value}/daily?start=${start}&size=500`)
    const rows = [...page.records].reverse()   // 接口按日期倒序，图表要正序
    const dates = rows.map((r) => r.tradeDate)
    const closes = rows.map((r) => +r.close)
    chart.value.setOption({
      animation: false,
      tooltip: { trigger: 'axis', axisPointer: { type: 'cross' } },
      legend: { data: ['K 线', 'MA20', 'MA60'], top: 0 },
      grid: [{ left: 56, right: 16, top: 30, height: '60%' }, { left: 56, right: 16, top: '76%', height: '14%' }],
      xAxis: [{ type: 'category', data: dates, boundaryGap: true },
        { type: 'category', data: dates, gridIndex: 1, axisLabel: { show: false } }],
      yAxis: [{ scale: true }, { gridIndex: 1, splitNumber: 2, axisLabel: { formatter: (v) => `${(v / 1e6).toFixed(0)}M` } }],
      dataZoom: [{ type: 'inside', xAxisIndex: [0, 1], start: 50, end: 100 }, { xAxisIndex: [0, 1], bottom: 4, height: 18 }],
      series: [
        // ECharts K 线数据顺序是 [开, 收, 低, 高]
        { name: 'K 线', type: 'candlestick', data: rows.map((r) => [+r.open, +r.close, +r.low, +r.high]),
          itemStyle: { color: UP, color0: DOWN, borderColor: UP, borderColor0: DOWN } },
        { name: 'MA20', type: 'line', data: sma(closes, 20), showSymbol: false, lineStyle: { width: 1 } },
        { name: 'MA60', type: 'line', data: sma(closes, 60), showSymbol: false, lineStyle: { width: 1 } },
        { name: '成交量', type: 'bar', xAxisIndex: 1, yAxisIndex: 1,
          data: rows.map((r) => ({ value: r.volume, itemStyle: { color: +r.close >= +r.open ? UP : DOWN } })) },
      ],
    }, true)
  } catch (e) {
    error.value = e.message
  }
}

async function loadRank() {
  try {
    rank.value = await api(`/api/rank?metric=${metric.value}&order=${order.value}&limit=20`)
  } catch (e) {
    error.value = e.message
  }
}

async function loadWatchlist() {
  watchError.value = ''
  if (!token.value) { watchlist.value = []; return }
  try {
    watchlist.value = await api('/api/watchlist')
  } catch (e) {
    watchError.value = e.message
  }
}

async function toggleWatch(sym, add) {
  try {
    await api(`/api/watchlist/${sym}`, { method: add ? 'POST' : 'DELETE' })
    await loadWatchlist()
  } catch (e) {
    watchError.value = e.message
  }
}

onMounted(async () => {
  try {
    stocks.value = await api('/api/stocks')
  } catch (e) {
    error.value = e.message
  }
  loadKline()
  loadRank()
  loadWatchlist()
})
watch(symbol, loadKline)
watch([metric, order], loadRank)
watch(token, loadWatchlist)
</script>

<template>
  <div class="row">
    <div style="flex: 3; min-width: 520px">
      <div class="card">
        <div class="form" style="margin-bottom: 8px">
          <label>股票
            <select v-model="symbol">
              <option v-for="s in stocks" :key="s.symbol" :value="s.symbol">{{ s.symbol }} · {{ s.name }}</option>
            </select>
          </label>
          <button class="ghost" :disabled="!token" @click="toggleWatch(symbol, true)">加入自选</button>
          <span class="muted" style="font-size: 12px">日线，不复权原始价（拆股日会有跳空）；最近约一年</span>
        </div>
        <div ref="chartEl" style="height: 460px"></div>
        <div v-if="error" class="error">{{ error }}</div>
      </div>
      <div class="card">
        <h3>自选股</h3>
        <div v-if="!token" class="muted">登录后可用（右上角填入令牌）</div>
        <div v-else-if="watchError" class="error">{{ watchError }}</div>
        <table v-else-if="watchlist.length">
          <tr><th>代码</th><th>名称</th><th class="num">收盘</th><th class="num">涨跌幅</th><th>日期</th><th></th></tr>
          <tr v-for="w in watchlist" :key="w.symbol" class="clickable" @click="symbol = w.symbol">
            <td>{{ w.symbol }}</td><td>{{ w.name }}</td><td class="num">{{ w.close ?? '-' }}</td>
            <td class="num" :class="cls(w.changePct)">{{ pct(w.changePct) }}</td><td>{{ w.tradeDate ?? '-' }}</td>
            <td><button class="ghost" @click.stop="toggleWatch(w.symbol, false)">移除</button></td>
          </tr>
        </table>
        <div v-else class="muted">还没有自选股</div>
      </div>
    </div>
    <div class="card" style="flex: 2; min-width: 360px">
      <h3>排行 <span class="muted" style="font-weight: normal">{{ rank?.tradeDate }}</span></h3>
      <div class="form" style="margin-bottom: 8px">
        <select v-model="metric"><option value="change">涨跌幅</option><option value="volume">成交量</option></select>
        <select v-model="order"><option value="desc">从高到低</option><option value="asc">从低到高</option></select>
      </div>
      <table v-if="rank">
        <tr><th>#</th><th>代码</th><th class="num">收盘</th><th class="num">涨跌幅</th><th class="num">成交量</th></tr>
        <tr v-for="r in rank.items" :key="r.symbol" class="clickable" @click="symbol = r.symbol">
          <td>{{ r.rank }}</td><td :title="r.name">{{ r.symbol }}</td><td class="num">{{ r.close }}</td>
          <td class="num" :class="cls(r.changePct)">{{ pct(r.changePct) }}</td>
          <td class="num">{{ (r.volume / 1e6).toFixed(1) }}M</td>
        </tr>
      </table>
    </div>
  </div>
</template>
