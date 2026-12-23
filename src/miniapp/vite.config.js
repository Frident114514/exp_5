import { createRequire } from 'node:module'
import { fileURLToPath, URL } from 'node:url'
import { defineConfig, loadEnv } from 'vite'

// @dcloudio/vite-plugin-uni 是 CJS 包，在 "type": "module" 下 default 会多包一层，
// 直接用 createRequire 取到函数本体，避免 "uni is not a function"。
// （该修复来自 M07 的 09c5d9d，合并时保留，不能退回 default import。）
const require = createRequire(import.meta.url)
const uni = require('@dcloudio/vite-plugin-uni').default

export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, process.cwd(), '')
  // H5 is served behind the public Caddy reverse proxy. Always use the
  // same-origin API path so a developer's local .env.local address cannot be
  // embedded into a production bundle and become unreachable on a phone.
  const useH5Proxy = process.env.UNI_PLATFORM === 'h5'
  return {
    define: useH5Proxy ? { 'import.meta.env.VITE_API_BASE_URL': JSON.stringify('/api/v1') } : {},
    server: {
      proxy: {
        // 仅发布建议放宽代理等待；搜索及其他请求保留既有预算。
        '/api/v1/search/post-suggestions': {
          target: env.VITE_DEV_API_TARGET || 'http://127.0.0.1:8080',
          changeOrigin: true,
          timeout: 40000,
          proxyTimeout: 40000,
        },
        '/api': {
          target: env.VITE_DEV_API_TARGET || 'http://127.0.0.1:8080',
          changeOrigin: true,
          // 搜索整次响应目标上限 20 秒、搜索客户端 25 秒；本地代理不能先于搜索截断。
          // 普通请求仍由前端 15 秒超时控制。
          timeout: 30000,
          proxyTimeout: 30000,
        },
      },
    },
    plugins: [uni()],
    resolve: {
      alias: {
        '@': fileURLToPath(new URL('./src', import.meta.url)),
      },
    },
  }
})

