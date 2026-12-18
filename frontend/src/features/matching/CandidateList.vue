<script setup lang="ts">
import GlassSurface from '../../components/GlassSurface.vue'
import { onMounted, ref, watch } from 'vue'
import { RouterLink } from 'vue-router'
import ItemPhoto from '../../components/ItemPhoto.vue'
import ItemStatus from '../../components/ItemStatus.vue'
import { useCursorPage } from '../../composables/useCursorPage'
import { errorMessage } from '../../services/api'
import {
  matchingApi,
  type CandidateFilter,
  type CandidatePerspective,
  type FeedbackAction,
  type MatchCandidate,
} from '../../services/matching'
import { useAuthStore } from '../../stores/auth'
import { formatLostPeriod } from './reportDisplay'

const props = defineProps<{ perspective: CandidatePerspective; subjectId: string }>()
const auth = useAuthStore()
const filters: { value: CandidateFilter; title: string; empty: string }[] = [
  { value: 'NEW', title: '新线索', empty: '暂无新线索' },
  { value: 'READ', title: '已读', empty: '暂无已读线索' },
  { value: 'IGNORED', title: '已忽略', empty: '暂无已忽略线索' },
  { value: 'UNAVAILABLE', title: '不可申请', empty: '暂无不可申请的线索' },
]
const selected = ref(filters[0]!)
const presentedFilter = ref(selected.value)
const updating = ref(false)
const feedbackError = ref('')
const { entries, nextCursor, loading, loaded, failure, load, loadMore, retry } = useCursorPage(
  cursor => auth.withSession(() =>
    matchingApi.candidates(props.perspective, props.subjectId, selected.value.value, cursor)),
)
watch(loading, busy => {
  if (!busy && !failure.value) presentedFilter.value = selected.value
})

const unavailableLabels: Record<string, string> = {
  ITEM_REMOVED: '拾获物已下架',
  NO_LONGER_OPEN: '拾获物或寻物登记已结束',
  CRITERIA_CHANGED: '更新后已不符合匹配条件',
  FOUND_TOO_EARLY: '拾获时间早于遗失开始时间',
  IN_VERIFICATION: '核验或交接中',
  REFRESHING: '匹配结果正在更新',
}

function selectFilter(filter: typeof filters[number]) {
  if (filter.value !== selected.value.value && !updating.value) {
    selected.value = filter
    feedbackError.value = ''
    void load()
  }
}

async function updateFeedback(candidate: MatchCandidate, action: FeedbackAction) {
  if (updating.value || loading.value) {
    return
  }
  updating.value = true
  feedbackError.value = ''
  try {
    await auth.withSession(csrf => matchingApi.feedback(candidate.id, action, csrf))
    await load()
  } catch (error) {
    feedbackError.value = errorMessage(error)
  } finally {
    updating.value = false
  }
}

onMounted(() => load())
</script>

<template>
  <GlassSurface as="section" class="match-panel" aria-labelledby="candidate-heading">
    <div class="match-heading">
      <h2 id="candidate-heading">匹配线索</h2>
      <button type="button" class="button secondary" :disabled="loading || updating" @click="load()">
        刷新线索
      </button>
    </div>
    <div class="match-actions" role="group" aria-label="筛选线索">
      <button
        v-for="filter in filters"
        :key="filter.value"
        type="button"
        class="button secondary candidate-filter"
        :aria-pressed="selected.value === filter.value"
        :disabled="updating"
        @click="selectFilter(filter)"
      >
        {{ filter.title }}
      </button>
    </div>

    <ul v-if="entries.length" class="match-list candidate-list refreshable-results" :aria-busy="loading" :inert="loading || !!failure">
      <li v-for="candidate in entries" :key="candidate.id" class="candidate">
        <RouterLink
          v-if="candidate.item"
          class="candidate-item"
          :to="{ name: 'item-detail', params: { id: candidate.item.id } }"
        >
          <div class="candidate-photo">
            <ItemPhoto :src="candidate.item.coverUrl" :alt="candidate.item.name" />
          </div>
          <div>
            <h3>{{ candidate.item.name }}</h3>
            <p class="item-excerpt">{{ candidate.item.description }}</p>
            <p class="item-meta">
              <ItemStatus :status="candidate.item.status" />
              <span>{{ candidate.item.areaLabel ?? '区域未标注' }}</span>
            </p>
          </div>
        </RouterLink>
        <dl v-if="candidate.loss" class="match-facts">
          <dt v-if="candidate.loss.areaLabel">匹配区域</dt>
          <dd v-if="candidate.loss.areaLabel">{{ candidate.loss.areaLabel }}</dd>
          <dt>遗失日期</dt>
          <dd>{{ formatLostPeriod(candidate.loss.lostFromDate, candidate.loss.lostToDate, date => date) }}</dd>
        </dl>
        <div v-if="candidate.reason" class="match-badges" aria-label="匹配理由">
          <span v-if="candidate.reason.categoryMatched">类别一致</span>
          <span v-if="candidate.reason.areaMatched">区域一致</span>
          <span v-for="tag in candidate.reason.matchedTags" :key="tag">特征重合 · {{ tag }}</span>
          <span v-if="candidate.reason.foundTimeUnknown">拾获时间未知</span>
        </div>
        <p v-if="candidate.unavailableReason" class="muted">
          {{ unavailableLabels[candidate.unavailableReason] ?? '线索当前不可申请' }}
        </p>
        <div class="match-actions">
          <RouterLink
            v-if="perspective === 'seeker' && candidate.canApply && candidate.item"
            class="button primary"
            :to="{
              name: 'claim-apply',
              params: { id: candidate.item.id },
              query: { candidate: candidate.id, report: subjectId },
            }"
          >
            申请认领
          </RouterLink>
          <button
            v-if="!candidate.ignoredAt && !candidate.readAt && candidate.status === 'ACTIVE'"
            type="button"
            class="button secondary"
            :disabled="updating || loading"
            @click="updateFeedback(candidate, 'MARK_READ')"
          >
            标为已读
          </button>
          <button
            v-if="!candidate.ignoredAt && candidate.status === 'ACTIVE'"
            type="button"
            class="button secondary"
            :disabled="updating || loading"
            @click="updateFeedback(candidate, 'IGNORE')"
          >
            忽略
          </button>
          <button
            v-if="candidate.ignoredAt && candidate.status === 'ACTIVE'"
            type="button"
            class="button secondary"
            :disabled="updating || loading"
            @click="updateFeedback(candidate, 'RESTORE')"
          >
            恢复线索
          </button>
        </div>
      </li>
    </ul>

    <p v-if="feedbackError" class="error-banner" role="alert">{{ feedbackError }}</p>
    <p v-if="loading && !loaded" class="muted" role="status">正在加载线索…</p>
    <div v-else-if="!entries.length && !failure" class="muted refreshable-results" role="status" :aria-busy="loading">
      <p>{{ presentedFilter.empty }}</p>
      <p v-if="presentedFilter.value === 'NEW'">登记或拾获物更新后，可刷新查看匹配结果。</p>
    </div>
    <p v-if="failure" class="error-banner" role="alert">{{ failure }}</p>
    <button v-if="failure" type="button" class="button secondary" :disabled="updating" @click="retry">
      重试
    </button>
    <button
      v-else-if="nextCursor"
      type="button"
      class="button secondary"
      :disabled="loading || updating"
      @click="loadMore"
    >
      加载更多线索
    </button>
  </GlassSurface>
</template>

<style scoped>
.candidate-filter[aria-pressed="true"] {
  border-color: var(--primary);
  background: var(--surface);
}

.candidate {
  display: grid;
  gap: 10px;
  padding-top: 12px;
  border-top: 1px solid var(--border);
}

.candidate-item {
  display: grid;
  grid-template-columns: 72px minmax(0, 1fr);
  align-items: center;
  gap: 12px;
  min-height: 72px;
  overflow-wrap: anywhere;
}

.candidate-item h3 {
  margin: 0;
  font-size: 17px;
}

.candidate-item:hover h3 {
  text-decoration: underline;
  text-underline-offset: 3px;
}

.candidate-photo {
  display: grid;
  overflow: hidden;
  aspect-ratio: 1;
  border-radius: 10px;
  background: var(--surface);
}

.candidate-photo :deep(img) {
  width: 100%;
  height: 100%;
  object-fit: cover;
}

.candidate-photo :deep(.photo-placeholder) {
  display: grid;
  place-items: center;
}
</style>
