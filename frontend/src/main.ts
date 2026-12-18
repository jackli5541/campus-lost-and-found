import { IconSet, Quasar } from 'quasar'
import materialSymbolsOutlined from 'quasar/icon-set/material-symbols-outlined'
import './css/material-symbols.css'
import 'quasar/src/css/index.sass'
import { createPinia } from 'pinia'
import { createApp } from 'vue'
import App from './App.vue'
import { makeRouter } from './router'
import { useAuthStore } from './stores/auth'
import './style.css'
import './features/social/social.css'
import './features/matching/matching.css'
import './css/app.scss'
import './css/ios.css'
import './css/glass.css'
import './css/continuous-corners.css'
import './css/elastic-interactions.css'

const app = createApp(App)
const pinia = createPinia()
const router = makeRouter(pinia)
app.use(Quasar, { iconSet: materialSymbolsOutlined })
// Preserve the icon names used throughout existing pages and use a single font.
const iconAliases: Record<string, string> = {
  person_outline: 'person', mic_none: 'mic', error_outline: 'error',
  delete_outline: 'delete', chat_bubble_outline: 'chat_bubble',
  remove_circle_outline: 'remove_circle', favorite_border: 'favorite',
  bookmark_border: 'bookmark', check_circle_outline: 'check_circle',
  info_outline: 'info', help_outline: 'help', visibility_off: 'visibility_off',
}
IconSet.iconMapFn = name => /^[a-z][a-z0-9_]*$/.test(name) && !name.startsWith('sym_')
  ? { icon: `sym_o_${iconAliases[name] ?? name}` }
  : undefined
app.use(pinia)
app.use(router)
app.mount('#app')
void useAuthStore(pinia).restore()

