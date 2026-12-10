<script setup>
import { ref } from 'vue'
import { token, setToken } from './api/http'

const input = ref(token.value)
const userId = () => {
  try {
    return JSON.parse(atob(token.value.split('.')[1].replace(/-/g, '+').replace(/_/g, '/'))).sub
  } catch {
    return null
  }
}
</script>

<template>
  <header class="topbar">
    <span class="brand">美股行情 · 回测</span>
    <nav>
      <RouterLink to="/market">行情</RouterLink>
      <RouterLink to="/backtest">回测</RouterLink>
      <RouterLink to="/alerts">价格提醒</RouterLink>
      <RouterLink to="/filings">公告搜索</RouterLink>
    </nav>
    <div class="token">
      <span v-if="token" class="muted">用户 {{ userId() ?? '?' }}</span>
      <input v-model="input" placeholder="粘贴令牌（scripts/dev_token.py）" @keyup.enter="setToken(input)" />
      <button @click="setToken(input)">保存</button>
      <button v-if="token" class="ghost" @click="setToken(''); input = ''">退出</button>
    </div>
  </header>
  <main><RouterView /></main>
  <footer class="muted">个人学习项目。回测基于历史数据，不代表未来收益；价格提醒使用模拟行情。</footer>
</template>
