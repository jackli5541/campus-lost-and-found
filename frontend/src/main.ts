import { Quasar } from 'quasar'
import '@quasar/extras/material-icons/material-icons.css'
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

const app = createApp(App)
const pinia = createPinia()
const router = makeRouter(pinia)
app.use(Quasar)
app.use(pinia)
app.use(router)
app.mount('#app')
void useAuthStore(pinia).restore()
