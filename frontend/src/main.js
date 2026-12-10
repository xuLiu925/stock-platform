import { createApp } from 'vue'
import { createRouter, createWebHistory } from 'vue-router'
import App from './App.vue'
import './style.css'

// 路由懒加载：每个页面单独一个 chunk，打开首页不用下载回测、公告页面的代码
const router = createRouter({
  history: createWebHistory(),
  routes: [
    { path: '/', redirect: '/market' },
    { path: '/market', component: () => import('./views/MarketView.vue') },
    { path: '/backtest', component: () => import('./views/BacktestView.vue') },
    { path: '/alerts', component: () => import('./views/AlertView.vue') },
    { path: '/filings', component: () => import('./views/FilingView.vue') },
  ],
})

createApp(App).use(router).mount('#app')
