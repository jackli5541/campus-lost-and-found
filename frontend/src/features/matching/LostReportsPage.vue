<script setup lang="ts">
import PageBack from '../../components/PageBack.vue'
import { onMounted } from 'vue'
import { RouterLink } from 'vue-router'
import { useCursorPage } from '../../composables/useCursorPage'
import { matchingApi } from '../../services/matching'
import { useAuthStore } from '../../stores/auth'
import { formatLostPeriod, reportStatusLabel } from './reportDisplay'

const auth = useAuthStore()
const { entries, nextCursor, loading, loaded, failure, load, loadMore, retry } = useCursorPage(
  cursor => auth.withSession(() => matchingApi.reports(cursor)),
)
onMounted(() => load())
</script>

<template>
  <section class="match-page">
    <PageBack fallback="/me" />
    <div class="match-heading">
      <h1>我的寻物登记</h1>
      <RouterLink class="button primary" :to="{ name: 'report-new' }">
        <q-icon name="add" size="20px" />
        登记寻物
      </RouterLink>
    </div>
    <ul v-if="entries.length" class="match-list refreshable-results" :aria-busy="loading">
      <li v-for="report in entries" :key="report.id">
        <RouterLink class="card match-panel report-link glass-surface" :to="{ name: 'report-detail', params: { id: report.id } }">
          <div class="match-heading">
            <h2>{{ report.category.label }} · {{ report.area.label }}</h2>
            <strong>{{ reportStatusLabel[report.status] }}</strong>
          </div>
          <p class="muted">{{ formatLostPeriod(report.lostStartAt, report.lostEndAt) }}</p>
          <div class="match-badges">
            <span v-for="tag in report.publicTags" :key="tag">{{ tag }}</span>
          </div>
        </RouterLink>
      </li>
    </ul>
    <p v-if="loading && !loaded" class="muted" role="status">正在加载寻物登记…</p>
    <p v-else-if="!entries.length && !failure" class="card state-card glass-surface">暂无寻物登记</p>
    <p v-if="failure" class="error-banner" role="alert">{{ failure }}</p>
    <button v-if="failure" type="button" class="button secondary" @click="retry">重试</button>
    <button v-else-if="nextCursor" type="button" class="button secondary" :disabled="loading" @click="loadMore">
      加载更多
    </button>
  </section>
</template>

<style scoped>
.report-link:hover h2 {
  text-decoration: underline;
  text-underline-offset: 3px;
}

.report-link strong {
  color: var(--primary);
}
</style>
