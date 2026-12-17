<script setup lang="ts">
import { watch } from 'vue'
import { RouterView, useRoute, useRouter } from 'vue-router'
import AssistantPanel from './features/assistant/AssistantPanel.vue'
import { useAssistantStore } from './features/assistant/assistantStore'
import { useAuthStore } from './stores/auth'

const auth = useAuthStore()
const assistant = useAssistantStore()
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
  <header class="site-header">
    <q-toolbar class="site-header-inner">
      <q-btn flat no-caps to="/items" class="q-pa-none" aria-label="校园失物招领首页">
        <span class="brand"><span class="brand-icon"><q-icon name="local_offer" size="22px" /></span>校园失物招领</span>
      </q-btn>
      <q-space />
      <div class="header-tools">
        <q-btn v-if="auth.status === 'guest' && !route.meta.guests" flat round icon="login" to="/login"
          aria-label="登录"><q-tooltip>登录</q-tooltip></q-btn>
        <q-btn v-if="route.name === 'items' || route.name === 'map'" flat round icon="forum"
          :to="{ name: 'conversations' }" aria-label="我的留言"><q-tooltip>我的留言</q-tooltip></q-btn>
      </div>
    </q-toolbar>
  </header>

  <div class="app-workspace" :class="{ 'with-assistant': assistant.open }">
    <main class="main-content">
      <q-card v-if="route.meta.private && auth.status !== 'user'" flat bordered class="state-card">
        <template v-if="auth.status === 'unknown'">
          <q-skeleton width="60%" type="text" />
          <p role="status">正在恢复登录状态…</p>
        </template>
        <template v-else-if="auth.status === 'unavailable'">
          <p role="alert">{{ auth.restoreError }}</p>
          <q-btn unelevated color="primary" label="重试" @click="auth.restore()" />
        </template>
      </q-card>
      <RouterView v-else :key="route.path" />
    </main>
    <AssistantPanel />
  </div>

  <nav class="bottom-nav" aria-label="主导航">
    <div class="bottom-nav-inner">
      <q-tabs align="justify" active-color="accent-ink" indicator-color="transparent" no-caps>
        <q-route-tab to="/items" :class="{ 'map-tab-active': route.name === 'map' }" icon="inventory_2" label="招领" @click="assistant.open = false" />
        <q-route-tab to="/notices" icon="campaign" label="寻物" @click="assistant.open = false" />
        <q-route-tab exact to="/me/comments" icon="chat_bubble_outline" label="我的评论" @click="assistant.open = false" />
        <q-route-tab to="/me" icon="person_outline" label="我的" @click="assistant.open = false" />
      </q-tabs>
      <q-btn flat stack no-caps icon="auto_awesome" label="寻物助手" class="assistant-nav"
        :class="{ 'assistant-nav--open': assistant.open }" aria-controls="assistant-panel"
        :aria-expanded="assistant.open" @click="assistant.open = true" />
    </div>
  </nav>
</template>

<style scoped>
@media (min-width: 1150px) {
  .with-assistant { display: grid; grid-template-columns: minmax(0, 1fr) auto; align-items: start; }
}
</style>
