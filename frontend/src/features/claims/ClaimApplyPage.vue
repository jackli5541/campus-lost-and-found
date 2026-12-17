<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { RouterLink, useRoute, useRouter } from 'vue-router'
import { ApiError, errorMessage } from '../../services/api'
import { claimApi, claimResultUncertain, type ClaimApplication } from '../../services/claims'
import { itemApi, type ItemDetail } from '../../services/items'
import { useAuthStore } from '../../stores/auth'

const props = defineProps<{ id: string }>()
const auth = useAuthStore()
const route = useRoute()
const router = useRouter()
const item = ref<ItemDetail>()
const proof = ref('')
const loading = ref(true)
const failure = ref('')
const submitting = ref(false)
const formError = ref('')
const needsRefresh = ref(false)
const uncertain = ref(false)
let attempt: { input: ClaimApplication; key: string } | undefined

const candidateId = computed(() => typeof route.query.candidate === 'string' ? route.query.candidate : undefined)
const reportId = computed(() => candidateId.value && typeof route.query.report === 'string' ? route.query.report : null)
const back = computed(() => reportId.value
  ? { name: 'report-detail', params: { id: reportId.value } }
  : { name: 'item-detail', params: { id: props.id } })
const canApply = computed(() => item.value?.status === 'OPEN' && item.value.publisher.id !== auth.profile?.id)
const proofLength = computed(() => [...proof.value.trim()].length)

async function load() {
  loading.value = true
  failure.value = ''
  item.value = undefined
  try {
    item.value = await itemApi.detail(props.id)
    needsRefresh.value = false
    formError.value = ''
  } catch (error) {
    failure.value = errorMessage(error)
  } finally {
    loading.value = false
  }
}

async function submit() {
  if (!item.value || !canApply.value || submitting.value || needsRefresh.value) {
    return
  }
  if (proofLength.value < 10 || proofLength.value > 500) {
    formError.value = '核验特征须为 10～500 个字符'
    return
  }
  const submission = attempt ?? {
    input: { expectedItemVersion: item.value.version, proof: proof.value.trim(), candidateId: candidateId.value },
    key: crypto.randomUUID(),
  }
  attempt = submission
  submitting.value = true
  formError.value = ''
  try {
    const result = await auth.withSession(csrf => claimApi.apply(props.id, submission.input, submission.key, csrf))
    await router.replace({ name: 'claim-detail', params: { id: result.claim.id } })
  } catch (error) {
    uncertain.value = claimResultUncertain(error)
    formError.value = uncertain.value
      ? '提交结果暂无法确认。可原样重试，或到我的认领核对。'
      : errorMessage(error)
    if (!uncertain.value) {
      attempt = undefined
      needsRefresh.value = error instanceof ApiError && [404, 409, 410].includes(error.status)
    }
  } finally {
    submitting.value = false
  }
}

onMounted(load)
</script>

<template>
  <section class="match-page">
    <RouterLink class="button secondary" :to="back">
      <q-icon name="arrow_back" size="20px" />
      {{ reportId ? '返回寻物登记' : '返回拾获物' }}
    </RouterLink>
    <h1>申请认领</h1>
    <p v-if="loading" class="card state-card" role="status">正在加载拾获物…</p>
    <div v-else-if="failure" class="card state-card">
      <p role="alert">{{ failure }}</p>
      <button type="button" class="button secondary" @click="load">重试</button>
    </div>
    <template v-else-if="item">
      <form v-if="canApply" class="card match-panel" @submit.prevent="submit">
        <h2>{{ item.name }}</h2>
        <p v-if="candidateId">此申请会关联对应的寻物登记。</p>
        <label class="item-field">
          核验特征
          <textarea
            v-model="proof"
            rows="5"
            maxlength="1000"
            required
            :readonly="submitting || uncertain"
            aria-describedby="claim-proof-help"
          />
        </label>
        <p id="claim-proof-help" class="muted">
          请填写 10～500 个字符，例如物品独有的磨损或标记。提交后，此次填写的内容会分享给发布者。
        </p>
        <p v-if="formError" class="error-banner" role="alert">{{ formError }}</p>
        <div class="match-actions">
          <RouterLink v-if="formError" class="button secondary" :to="{ name: 'my-claims' }">
            查看我的认领
          </RouterLink>
          <button v-if="needsRefresh" type="button" class="button secondary" @click="load">刷新拾获物</button>
          <button v-else type="submit" class="button primary" :disabled="submitting">
            {{ submitting ? '正在提交…' : uncertain ? '原样重试' : '提交认领申请' }}
          </button>
        </div>
      </form>
      <p v-else class="card state-card">此拾获物当前无法申请认领。</p>
    </template>
  </section>
</template>
