import vue from '@vitejs/plugin-vue'
import { defineConfig, loadEnv, type ProxyOptions } from 'vite'
import { quasar, transformAssetUrls } from '@quasar/vite-plugin'

const sassVariables = decodeURIComponent(new URL('./src/css/quasar.variables.scss', import.meta.url).pathname)
  .replace(/^\/(?=[A-Za-z]:\/)/, '')

export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, '.', '')
  const proxy: Record<string, ProxyOptions> = {
    '/api/v1': { target: env.CAMPUS_API_TARGET || 'http://127.0.0.1:8080' },
  }
  if (env.AMAP_SECURITY_CODE) {
    proxy['^/_AMapService/'] = {
      target: 'https://restapi.amap.com',
      changeOrigin: true,
      rewrite(path) {
        const url = new URL(path, 'https://restapi.amap.com')
        url.searchParams.set('jscode', env.AMAP_SECURITY_CODE)
        return url.pathname.slice('/_AMapService'.length) + url.search
      },
    }
  }
  return {
    plugins: [vue({ template: { transformAssetUrls } }), quasar({ sassVariables })],
    server: { host: 'localhost', port: 5173, strictPort: true, proxy },
    preview: { host: 'localhost', port: 5173, strictPort: true, proxy },
  }
})
