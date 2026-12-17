<script setup lang="ts">
import { onMounted } from 'vue'
import { RouterLink } from 'vue-router'
import { useCursorPage } from '../../composables/useCursorPage'
import { claimApi } from '../../services/claims'
import { formatTime } from '../../services/items'
import { useAuthStore } from '../../stores/auth'
import { claimStatusLabels } from './claimDisplay'

const props = defineProps<{ id?: string }>()
const auth = useAuthStore()
const { entries, nextCursor, loading, failure, load, loadMore, retry } = useCursorPage(async cursor => {
  const page = await auth.withSession(() => claimApi.list(props.id, cursor))
  return { ...page, items: page.items.map(entry => ({ ...entry, id: entry.claim.id })) }
})

onMounted(() => load())
</script>

<template>
  <section class="match-page">
    <RouterLink class="button secondary" :to="{ name: id ? 'my-items' : 'profile' }">
      <q-icon name="arrow_back" size="20px" />
      {{ id ? '返回我的发布' : '返回个人信息' }}
    </RouterLink>
    <div class="match-heading">
      <h1>{{ id ? '收到的认领申请' : '我的认领' }}</h1>
      <button type="button" class="button secondary" :disabled="loading" @click="load()">刷新</button>
    </div>
    <ul v-if="entries.length" class="match-list">
      <li v-for="entry in entries" :key="entry.id">
        <RouterLink
          class="card match-panel"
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
    <p v-if="loading" class="card state-card" role="status">正在加载认领记录…</p>
    <div v-else-if="failure" class="card state-card">
      <p role="alert">{{ failure }}</p>
      <button type="button" class="button secondary" @click="retry">重试</button>
    </div>
    <p v-else-if="!entries.length" class="card state-card">暂无认领申请。</p>
    <button v-else-if="nextCursor" type="button" class="button secondary" @click="loadMore">加载更多</button>
  </section>
</template>
