<script setup>
import { ref } from 'vue'
import { api } from '../api/http'

const q = ref('dividend')
const symbol = ref('')
const result = ref(null)
const hits = ref([])
const error = ref('')
const loading = ref(false)

// 高亮片段来自 SEC 公告原文，ES 只给关键词加了 <em>。直接 v-html 的话，原文里如果有 <script>、
// <img onerror> 之类就会执行（XSS）。所以先把整段转义，再只把 <em> / </em> 还原回来
function safeHighlight(s) {
  const escaped = s.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;')
  return escaped.replace(/&lt;em&gt;/g, '<em>').replace(/&lt;\/em&gt;/g, '</em>')
}

async function search(cursor) {
  error.value = ''
  loading.value = true
  try {
    const params = new URLSearchParams({ q: q.value, size: '10' })
    if (symbol.value) params.set('symbol', symbol.value)
    if (cursor) params.set('cursor', cursor)
    const r = await api(`/api/filings/search?${params}`)
    result.value = r
    hits.value = cursor ? [...hits.value, ...r.hits] : r.hits
  } catch (e) {
    error.value = e.message
  } finally {
    loading.value = false
  }
}
</script>

<template>
  <div class="card">
    <h3>SEC 公告关键词搜索</h3>
    <div class="form">
      <label>关键词（英文）<input v-model="q" style="width: 320px" @keyup.enter="search()" /></label>
      <label>股票（可选）<input v-model="symbol" placeholder="如 MSFT" style="width: 90px" @keyup.enter="search()" /></label>
      <button :disabled="!q || loading" @click="search()">搜索</button>
    </div>
    <div v-if="error" class="error">{{ error }}</div>
    <div v-if="result" class="muted" style="margin-top: 8px; font-size: 12px">共 {{ result.total }} 条，耗时 {{ result.tookMs }} ms</div>
  </div>
  <div v-for="h in hits" :key="h.chunkId" class="card">
    <div><b>{{ h.symbol }}</b> · {{ h.form }} · {{ h.filingDate }} · <span class="muted">{{ h.section }}</span></div>
    <p v-for="(s, i) in h.highlights" :key="i" style="margin: 6px 0; font-size: 13px" v-html="safeHighlight(s)"></p>
    <a :href="h.url" target="_blank" rel="noopener noreferrer" style="font-size: 12px">原文（sec.gov）</a>
  </div>
  <button v-if="result?.nextCursor && hits.length < result.total" class="ghost" :disabled="loading" @click="search(result.nextCursor)">加载更多</button>
</template>
