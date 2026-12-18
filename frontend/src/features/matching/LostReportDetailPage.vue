<script setup lang="ts">
import GlassSurface from '../../components/GlassSurface.vue'
import PageBack from '../../components/PageBack.vue'
import { onMounted, ref } from 'vue'
import { RouterLink, useRoute } from 'vue-router'
import { ApiError, errorMessage } from '../../services/api'
import ItemPhoto from '../../components/ItemPhoto.vue'
import { matchingApi, type ReportDetail } from '../../services/matching'
import { useAuthStore } from '../../stores/auth'
import CandidateList from './CandidateList.vue'
import LostNoticeManager from './LostNoticeManager.vue'
import { formatLostPeriod, reportStatusLabel } from './reportDisplay'

const props = defineProps<{ id: string }>()
const auth = useAuthStore()
const route = useRoute()
const detail = ref<ReportDetail>()
const loading = ref(true)
const failure = ref('')
const closing = ref(false)
const closeError = ref('')
const refreshRequired = ref(false)
const confirmation = ref<HTMLDialogElement>()
let closingAttempt: { version: string; key: string } | undefined

async function load() {
  loading.value = true
  failure.value = ''
  try {
    detail.value = await auth.withSession(() => matchingApi.report(props.id))
    if (detail.value.report.version !== closingAttempt?.version) {
      closingAttempt = undefined
    }
  } catch (error) {
    failure.value = errorMessage(error)
    detail.value = undefined
  } finally {
    loading.value = false
  }
}

function confirmClose() {
  closeError.value = ''
  refreshRequired.value = false
  confirmation.value?.showModal()
}

function reloadAfterConflict() {
  confirmation.value?.close()
  void load()
}

async function closeReport() {
  const report = detail.value?.report
  if (!report || closing.value || refreshRequired.value) {
    return
  }
  if (closingAttempt?.version !== report.version) {
    closingAttempt = { version: report.version, key: crypto.randomUUID() }
  }
  const attempt = closingAttempt
  closeError.value = ''
  closing.value = true
  try {
    await auth.withSession(csrf => matchingApi.close(props.id, attempt.version, attempt.key, csrf))
    closingAttempt = undefined
    confirmation.value?.close()
    await load()
  } catch (error) {
    closeError.value = errorMessage(error)
    if (error instanceof ApiError && (error.status === 0 || error.status >= 500)) {
      closeError.value = '关闭结果暂无法确认。可重试同一操作，或刷新登记核对。'
    } else {
      closingAttempt = undefined
      refreshRequired.value = error instanceof ApiError && [404, 409].includes(error.status)
    }
  } finally {
    closing.value = false
  }
}

onMounted(load)
</script>

<template>
  <section class="match-page">
    <PageBack :fallback="{ name: 'my-reports' }" />
    <h1>寻物登记详情</h1>
    <p v-if="loading" class="card state-card glass-surface" role="status">正在加载寻物登记…</p>
    <div v-else-if="failure" class="card state-card glass-surface">
      <p role="alert">{{ failure }}</p>
      <button type="button" class="button secondary" @click="load">重试</button>
    </div>
    <template v-else-if="detail">
      <p v-if="route.query.publication === 'unconfirmed'" class="error-banner" role="status">
        寻物登记已保存，暂未确认启事是否公开。请在下方查看发布状态，需要时可重新发布。
      </p>
      <GlassSurface as="article" class="match-panel">
        <div class="match-heading">
          <h2>{{ detail.report.category.label }} · {{ detail.report.area.label }}</h2>
          <strong>{{ reportStatusLabel[detail.report.status] }}</strong>
        </div>
        <div v-if="detail.photoUrl" class="item-field">
          <span>物品照片</span>
          <div class="report-detail-photo"><ItemPhoto :src="detail.photoUrl" alt="寻物登记照片" eager /></div>
        </div>
        <dl class="match-facts">
          <dt>遗失时段</dt>
          <dd>{{ formatLostPeriod(detail.report.lostStartAt, detail.report.lostEndAt) }}</dd>
          <dt>公开特征</dt>
          <dd class="match-badges">
            <span v-for="tag in detail.report.publicTags" :key="tag">{{ tag }}</span>
          </dd>
          <dt v-if="detail.privateProof">私密特征</dt>
          <dd v-if="detail.privateProof" class="report-proof">{{ detail.privateProof }}</dd>
        </dl>
        <div v-if="detail.report.status === 'OPEN'" class="match-actions">
          <RouterLink class="button secondary" :to="{ name: 'report-edit', params: { id } }">
            编辑登记
          </RouterLink>
          <button type="button" class="button secondary danger-text" @click="confirmClose">关闭登记</button>
        </div>
        <RouterLink
          v-else-if="detail.report.status === 'VERIFYING' || detail.report.status === 'FOUND'"
          class="button secondary"
          :to="{ name: 'my-claims' }"
        >
          查看我的认领
        </RouterLink>
      </GlassSurface>
      <GlassSurface as="article" class="match-panel">
        <LostNoticeManager :key="detail.report.version" :report-id="id" :report="detail.report" :expanded="route.query.notice === '1'" />
      </GlassSurface>
      <CandidateList perspective="seeker" :subject-id="id" />
    </template>

    <dialog
      ref="confirmation"
      class="item-dialog glass-surface glass-surface--raised"
      aria-labelledby="close-report-heading"
      @cancel="closing && $event.preventDefault()"
    >
      <form @submit.prevent="closeReport">
        <h2 id="close-report-heading">关闭这条寻物登记？</h2>
        <p>关闭后将停止匹配，已有线索会保留在历史中。</p>
        <p v-if="closeError" class="error-banner" role="alert">{{ closeError }}</p>
        <div class="match-actions">
          <button type="button" class="button secondary" autofocus :disabled="closing" @click="confirmation?.close()">
            取消
          </button>
          <button v-if="closeError" type="button" class="button secondary" :disabled="closing" @click="reloadAfterConflict">
            刷新登记
          </button>
          <button v-if="!refreshRequired" class="button primary" :disabled="closing">
            {{ closing ? '正在关闭…' : '确认关闭' }}
          </button>
        </div>
      </form>
    </dialog>
  </section>
</template>

<style scoped>
.report-detail-photo {
  width: 100%;
  height: clamp(160px, 44vw, 300px);
  overflow: hidden;
  border-radius: 12px;
  background: var(--accent);
}
.report-detail-photo > .q-img { height: 100%; }

.report-proof {
  white-space: pre-wrap;
}
</style>
