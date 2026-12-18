<script setup lang="ts">
import PageBack from '../../components/PageBack.vue'
import { onMounted } from 'vue'
import { RouterLink } from 'vue-router'
import { useCursorPage } from '../../composables/useCursorPage'
import { claimApi } from '../../services/claims'
import { formatTime } from '../../services/items'
import { useAuthStore } from '../../stores/auth'
import { claimStatusLabels } from './claimDisplay'

const props = defineProps<{ id?: string }>()
const auth = useAuthStore()
const { entries, nextCursor, loading, loaded, failure, load, loadMore, retry } = useCursorPage(async cursor => {
  const page = await auth.withSession(() => claimApi.list(props.id, cursor))
  return { ...page, items: page.items.map(entry => ({ ...entry, id: entry.claim.id })) }
})

onMounted(() => load())
</script>

<template>
  <section class="match-page">
    <PageBack :fallback="{ name: id ? 'my-items' : 'profile' }" />
    <div class="match-heading">
      <h1>{{ id ? '收到的认领申请' : '我的认领' }}</h1>
      <button type="button" class="button secondary" :disabled="loading" @click="load()">刷新</button>
    </div>
    <ul v-if="entries.length" class="match-list refreshable-results" :aria-busy="loading">
      <li v-for="entry in entries" :key="entry.id">
        <RouterLink
          class="card match-panel glass-surface"
          :to="{ name: 'claim-detail', params: { id: entry.id } }"
        >
          <div class="match-heading">
            <h2>{{ entry.itemName ?? '拾获物已下架' }}</h2>
            <strong>{{ claimStatusLabels[entry.claim.status] }}</strong>
          </div>
          <time :datetime="entry.updatedAt" class="muted">更新于 {{ formatTime(entry.updatedAt) }}</time>
          <span v-if="entry.allowedActions.includes('SELECT')">可处理申请</span>
        </RouterLink>
      </li>
    </ul>
    <p v-if="loading && !loaded" class="card state-card glass-surface" role="status">正在加载认领记录…</p>
    <div v-else-if="failure" class="card state-card glass-surface">
      <p role="alert">{{ failure }}</p>
      <button type="button" class="button secondary" @click="retry">重试</button>
    </div>
    <p v-else-if="!entries.length" class="card state-card glass-surface">暂无认领申请。</p>
    <button v-else-if="nextCursor" type="button" class="button secondary" :disabled="loading" @click="loadMore">加载更多</button>
  </section>
</template>
