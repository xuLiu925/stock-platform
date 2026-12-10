<script setup>
import { onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { api, token } from '../api/http'

const stocks = ref([])
const form = ref({ symbol: 'AAPL', direction: 'ABOVE', targetPrice: null })
const alerts = ref([])
const notifications = ref([])
const error = ref('')
let timer = null

async function refresh() {
  if (!token.value) { alerts.value = []; notifications.value = []; return }
  try {
    ;[alerts.value, notifications.value] = await Promise.all([api('/api/alerts'), api('/api/alerts/notifications')])
    error.value = ''
  } catch (e) {
    error.value = e.message
  }
}

async function create() {
  error.value = ''
  try {
    await api('/api/alerts', { method: 'POST', body: form.value })
    form.value.targetPrice = null
    refresh()
  } catch (e) {
    error.value = e.message
  }
}

async function cancel(id) {
  try {
    await api(`/api/alerts/${id}`, { method: 'DELETE' })
    refresh()
  } catch (e) {
    error.value = e.message
  }
}

const statusText = { ACTIVE: '生效中', TRIGGERED: '已触发', CANCELLED: '已取消' }
const time = (t) => t?.replace('T', ' ').slice(0, 19)

onMounted(async () => {
  try {
    stocks.value = await api('/api/stocks')
  } catch (e) {
    error.value = e.message
  }
  refresh()
  // 简单起见用轮询（3 秒）。要做到实时可以用 SSE / WebSocket，由通知消费者推给在线用户
  timer = setInterval(refresh, 3000)
})
onBeforeUnmount(() => clearInterval(timer))
watch(token, refresh)
</script>

<template>
  <div class="card">
    <h3>新建价格提醒</h3>
    <div class="form">
      <label>股票
        <select v-model="form.symbol">
          <option v-for="s in stocks" :key="s.symbol" :value="s.symbol">{{ s.symbol }}</option>
        </select>
      </label>
      <label>条件
        <select v-model="form.direction"><option value="ABOVE">价格 ≥</option><option value="BELOW">价格 ≤</option></select>
      </label>
      <label>目标价 <input v-model.number="form.targetPrice" type="number" step="0.01" min="0" style="width: 110px" /></label>
      <button :disabled="!token || !form.targetPrice" @click="create">创建</button>
    </div>
    <div class="muted" style="font-size: 12px; margin-top: 6px">
      行情是<b>模拟</b>的：围绕最近一个交易日收盘价随机波动（每秒一跳，长期偏离约 ±5%），只用来演示 Kafka 流式处理，不是真实价格。{{ token ? '' : '需要登录。' }}
    </div>
    <div v-if="error" class="error">{{ error }}</div>
  </div>
  <div class="row">
    <div class="card" style="flex: 1; min-width: 420px">
      <h3>我的提醒</h3>
      <table v-if="alerts.length">
        <tr><th>股票</th><th>条件</th><th>状态</th><th class="num">触发价</th><th>触发时间（UTC）</th><th></th></tr>
        <tr v-for="a in alerts" :key="a.id">
          <td>{{ a.symbol }}</td><td>{{ a.direction === 'ABOVE' ? '≥' : '≤' }} {{ a.targetPrice }}</td>
          <td>{{ statusText[a.status] }}</td><td class="num">{{ a.triggeredPrice ?? '-' }}</td><td>{{ time(a.triggeredAt) ?? '-' }}</td>
          <td><button v-if="a.status === 'ACTIVE'" class="ghost" @click="cancel(a.id)">取消</button></td>
        </tr>
      </table>
      <div v-else class="muted">{{ token ? '还没有提醒' : '登录后可用' }}</div>
    </div>
    <div class="card" style="flex: 1; min-width: 420px">
      <h3>通知 <span class="muted" style="font-weight: normal; font-size: 12px">每 3 秒刷新</span></h3>
      <table v-if="notifications.length">
        <tr><th>时间（UTC）</th><th>内容</th></tr>
        <tr v-for="n in notifications" :key="n.id"><td>{{ time(n.tickTime) }}</td><td>{{ n.message }}</td></tr>
      </table>
      <div v-else class="muted">暂无通知</div>
    </div>
  </div>
</template>
