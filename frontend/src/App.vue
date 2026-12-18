<script setup lang="ts">
import { defineAsyncComponent, ref, watch } from 'vue'
import { RouterView, useRoute, useRouter } from 'vue-router'
import { useAssistantStore } from './features/assistant/assistantStore'
import { useAuthStore } from './stores/auth'

const AssistantPanel = defineAsyncComponent(() => import('./features/assistant/AssistantPanel.vue'))
const auth = useAuthStore()
const assistant = useAssistantStore()
const assistantMounted = ref(assistant.open)
watch(() => assistant.open, open => { if (open) assistantMounted.value = true })
const dateLabel = new Intl.DateTimeFormat('zh-CN', { month: 'numeric', day: 'numeric', weekday: 'short', timeZone: 'Asia/Shanghai' }).format(new Date())
const route = useRoute()
const router = useRouter()

watch(
  () => [auth.status, route.fullPath],
  () => {
    if (route.meta.private && auth.status === 'guest') {
      void router.replace({ name: 'login', query: { next: route.fullPath } })
    }
  },
)
</script>

<template>
  <header class="site-header glass-app-header" :class="{ 'items-home-header': route.name === 'items' }">
    <q-toolbar class="site-header-inner">
      <q-btn flat no-caps to="/items" class="q-pa-none" aria-label="温州大学校园失物招领首页">
        <span class="brand"><img class="brand-emblem" src="/branding/wzu-icon.png" alt="" /><span class="brand-text"><span class="brand-school">温州大学<span v-if="route.name === 'items'" class="header-date"> · {{ dateLabel }}</span></span><span>校园失物招领</span></span></span>
      </q-btn>
      <q-space />
      <div class="header-tools">
        <q-btn v-if="auth.status === 'guest' && !route.meta.guests" flat round icon="login" to="/login"
          class="glass-surface glass-surface--raised"
          aria-label="登录"><q-tooltip>登录</q-tooltip></q-btn>
        <q-btn v-if="route.name === 'items' && auth.status === 'user'" flat round icon="chat_bubble_outline"
          class="glass-surface glass-surface--raised"
          :to="{ name: 'my-comments' }" aria-label="我的评论"><q-tooltip>我的评论</q-tooltip></q-btn>
        <q-btn v-if="route.name === 'items' || route.name === 'map'" flat round icon="forum"
          class="glass-surface glass-surface--raised"
          :to="{ name: 'conversations' }" aria-label="我的留言"><q-tooltip>我的留言</q-tooltip></q-btn>
      </div>
    </q-toolbar>
  </header>

  <div class="app-workspace" :class="{ 'with-assistant': assistant.open, 'items-home-workspace': route.name === 'items' }">
    <main class="main-content">
      <q-card v-if="route.meta.private && auth.status !== 'user'" flat bordered class="state-card glass-surface">
        <template v-if="auth.status === 'unknown'">
          <q-skeleton width="60%" type="text" />
          <p role="status">正在恢复登录状态…</p>
        </template>
        <template v-else-if="auth.status === 'unavailable'">
          <p role="alert">{{ auth.restoreError }}</p>
          <q-btn unelevated color="primary" label="重试" @click="auth.restore()" />
        </template>
      </q-card>
      <RouterView v-else v-slot="{ Component }">
        <Transition name="route-page" @leave="(_element, done) => done()">
          <component :is="Component" :key="route.path" />
        </Transition>
      </RouterView>
    </main>
    <AssistantPanel v-if="assistantMounted" />
  </div>

  <nav class="bottom-nav glass-app-nav" :class="{ 'map-page-nav': route.name === 'map' }" aria-label="主导航">
    <div class="bottom-nav-inner glass-surface glass-surface--raised">
      <q-tabs align="justify" active-color="accent-ink" indicator-color="transparent" no-caps>
        <q-route-tab to="/items" icon="inventory_2" label="招领" :ripple="false" @click="assistant.open = false" />
        <q-route-tab to="/notices" icon="campaign" label="寻物" :ripple="false" @click="assistant.open = false" />
      </q-tabs>
      <q-tabs align="justify" active-color="accent-ink" indicator-color="transparent" no-caps>
        <q-route-tab exact to="/map" icon="map" label="地图" :ripple="false" @click="assistant.open = false" />
        <q-route-tab to="/me" icon="person_outline" label="我的" :ripple="false" @click="assistant.open = false" />
      </q-tabs>
    </div>
    <q-btn round stack no-caps unelevated :ripple="false" icon="auto_awesome" label="寻物助手" class="assistant-nav glass-surface glass-surface--raised"
      :class="{ 'assistant-nav--open': assistant.open }" aria-label="寻物助手" aria-controls="assistant-panel"
      :aria-expanded="assistant.open" @click="assistant.open = !assistant.open" />
  </nav>
</template>

<style scoped>
@media (min-width: 1150px) {
  .with-assistant { display: grid; grid-template-columns: minmax(0, 1fr) auto; align-items: start; }
}
</style>
