import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

// 开发时页面在 5173，接口经 Vite 代理转到网关 8080：浏览器看来是同源，不需要 CORS。
// 部署后由 Nginx 提供页面并把 /api 反向代理到网关，同样是同源。
export default defineConfig({
  plugins: [vue()],
  server: {
    port: 5173,
    proxy: { '/api': 'http://localhost:8080' },
  },
  build: {
    // ECharts 单独打包：页面代码改了，用户浏览器里缓存的 ECharts 不用重新下载
    rollupOptions: { output: { manualChunks: { echarts: ['echarts/core', 'echarts/charts', 'echarts/components', 'echarts/renderers'] } } },
  },
})
