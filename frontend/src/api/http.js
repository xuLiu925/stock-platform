// 所有接口都经网关（同源 /api），统一解包 ApiResponse {code, message, data}。
import { ref } from 'vue'

const TOKEN_KEY = 'sp_token'
// 开发用：令牌由 scripts/dev_token.py 签发后粘贴进来。存 localStorage 有被 XSS 读走的风险，
// 正式做法是登录接口下发 HttpOnly Cookie（见 README 已知限制）
export const token = ref(localStorage.getItem(TOKEN_KEY) || '')

export function setToken(t) {
  token.value = (t || '').trim()
  if (token.value) localStorage.setItem(TOKEN_KEY, token.value)
  else localStorage.removeItem(TOKEN_KEY)
}

export class ApiError extends Error {
  constructor(status, code, message) {
    super(message)
    this.status = status
    this.code = code
  }
}

export async function api(path, { method = 'GET', body, headers = {} } = {}) {
  const h = { ...headers }
  if (token.value) h.Authorization = `Bearer ${token.value}`
  if (body !== undefined) h['Content-Type'] = 'application/json'
  const resp = await fetch(path, { method, headers: h, body: body === undefined ? undefined : JSON.stringify(body) })
  let json = null
  try {
    json = await resp.json()
  } catch {
    /* 网关返回的 401/403 可能没有响应体 */
  }
  if (resp.status === 401) throw new ApiError(401, 40100, '需要登录：在右上角填入令牌')
  if (resp.status === 403) throw new ApiError(403, 40300, '没有权限')
  if (resp.status === 429) throw new ApiError(429, 42900, json?.message || '请求太频繁，请稍后再试')
  if (!json) throw new ApiError(resp.status, -1, `请求失败（HTTP ${resp.status}）`)
  if (json.code !== 0) throw new ApiError(resp.status, json.code, json.message)
  return json.data
}
