<script setup lang="ts">
import GlassSurface from '../../components/GlassSurface.vue'
import PageBack from '../../components/PageBack.vue'
import { computed, onMounted, ref } from 'vue'
import { RouterLink, useRouter } from 'vue-router'
import { ApiError, errorMessage } from '../../services/api'
import { claimApi, claimResultUncertain, type ClaimAction, type ClaimActionInput, type ClaimDetail } from '../../services/claims'
import { formatTime } from '../../services/items'
import { socialApi } from '../../services/social'
import { useAuthStore } from '../../stores/auth'
import { useItemFeed } from '../../stores/itemFeed'
import { claimActionLabels, claimEventLabel, claimStatusLabels } from './claimDisplay'

const props = defineProps<{ id: string }>()
const auth = useAuthStore()
const feed = useItemFeed()
const router = useRouter()

const detail = ref<ClaimDetail>()
const loading = ref(true)
const failure = ref('')
const contactFailure = ref('')
const contacting = ref(false)
const dialog = ref<HTMLDialogElement>()
const selection = ref<ClaimAction>()
const reason = ref('')
const submitting = ref(false)
const actionError = ref('')
const needsRefresh = ref(false)
const uncertain = ref(false)
let attempt: { input: ClaimActionInput; key: string } | undefined

const summary = computed(() => detail.value?.summary)
const back = computed(() => detail.value?.publisher
  ? { name: 'item-claims', params: { id: detail.value.summary.item.id } }
  : { name: 'my-claims' })

const confirmations: Record<ClaimAction, string> = {
  SELECT: '选中后可通过站内留言与申请人约定线下交接。',
  REJECT: '拒绝理由会发送给这位申请人。',
  WITHDRAW: '撤回后，这次认领申请将结束。',
  CANCEL_HANDOVER: '取消后，拾获物会重新开放认领。',
  COMPLETE: '请确认物品已经在线下交还给申请人。完成后，其他待处理申请将关闭。',
}

async function load() {
  loading.value = true
  failure.value = ''
  detail.value = undefined
  try {
    detail.value = await auth.withSession(() => claimApi.detail(props.id))
  } catch (error) {
    failure.value = errorMessage(error)
  } finally {
    loading.value = false
  }
}

function open(action: ClaimAction) {
  selection.value = action
  reason.value = ''
  actionError.value = ''
  needsRefresh.value = false
  uncertain.value = false
  attempt = undefined
  dialog.value?.showModal()
}

function close() {
  if (!submitting.value && !uncertain.value) {
    dialog.value?.close()
  }
}

function checkResult() {
  dialog.value?.close()
  void load()
}

async function submit() {
  const current = summary.value
  const action = selection.value
  if (!current || !action || submitting.value || needsRefresh.value) {
    return
  }
  const rejection = action === 'REJECT' ? reason.value.trim() : undefined
  if (action === 'REJECT' && (!rejection || [...rejection].length > 200)) {
    actionError.value = '请填写 1～200 个字符的拒绝理由'
    return
  }
  const submission = attempt ?? {
    input: {
      type: action,
      expectedVersion: current.claim.version,
      expectedItemVersion: current.item.version,
      reason: rejection,
    },
    key: crypto.randomUUID(),
  }
  attempt = submission
  submitting.value = true
  actionError.value = ''
  try {
    await auth.withSession(csrf => claimApi.action(props.id, submission.input, submission.key, csrf))
    feed.invalidate()
    checkResult()
  } catch (error) {
    uncertain.value = claimResultUncertain(error)
    actionError.value = uncertain.value
      ? '操作结果暂无法确认。可原样重试，或刷新详情核对。'
      : errorMessage(error)
    if (!uncertain.value) {
      attempt = undefined
      needsRefresh.value = error instanceof ApiError && [404, 409, 410].includes(error.status)
    }
  } finally {
    submitting.value = false
  }
}

async function openConversation() {
  const contact = detail.value?.contactUserId
  if (!contact || contacting.value) {
    return
  }
  contacting.value = true
  contactFailure.value = ''
  try {
    const conversation = await auth.withSession(csrf => socialApi.startConversation(contact, csrf))
    await router.push({ name: 'conversation', params: { id: conversation.id } })
  } catch (error) {
    contactFailure.value = errorMessage(error)
  } finally {
    contacting.value = false
  }
}

onMounted(load)
</script>

<template>
  <section class="match-page">
    <PageBack :fallback="back" />
    <h1>认领申请详情</h1>
    <p v-if="loading" class="card state-card glass-surface" role="status">正在加载认领申请…</p>
    <div v-else-if="failure" class="card state-card glass-surface">
      <p role="alert">{{ failure }}</p>
      <button type="button" class="button secondary" @click="load">重试</button>
    </div>
    <template v-else-if="detail && summary">
      <GlassSurface as="article" class="match-panel">
        <div class="match-heading">
          <h2>{{ summary.itemName ?? '拾获物已下架' }}</h2>
          <strong>{{ claimStatusLabels[summary.claim.status] }}</strong>
        </div>
        <dl class="match-facts">
          <dt>核验特征</dt>
          <dd class="claim-text">{{ detail.proof }}</dd>
          <dt v-if="detail.rejectionReason">拒绝理由</dt>
          <dd v-if="detail.rejectionReason" class="claim-text">{{ detail.rejectionReason }}</dd>
        </dl>
        <div class="match-actions">
          <RouterLink
            v-if="!summary.itemRemoved"
            class="button secondary"
            :to="{ name: 'item-detail', params: { id: summary.item.id } }"
          >
            查看拾获物
          </RouterLink>
          <RouterLink
            v-if="detail.reportId"
            class="button secondary"
            :to="{ name: 'report-detail', params: { id: detail.reportId } }"
          >
            查看寻物登记
          </RouterLink>
          <button
            v-if="detail.contactUserId"
            type="button"
            class="button secondary"
            :disabled="contacting"
            @click="openConversation"
          >
            {{ contacting ? '正在打开会话…' : '联系对方' }}
          </button>
          <button
            v-for="action in summary.allowedActions"
            :key="action"
            type="button"
            class="button"
            :class="action === 'SELECT' || action === 'COMPLETE' ? 'primary' : 'secondary'"
            @click="open(action)"
          >
            {{ claimActionLabels[action] }}
          </button>
        </div>
        <p v-if="contactFailure" class="error-banner" role="alert">{{ contactFailure }}</p>
      </GlassSurface>
      <GlassSurface as="section" class="match-panel" aria-labelledby="claim-timeline">
        <h2 id="claim-timeline">处理记录</h2>
        <ol class="match-list">
          <li v-for="(event, index) in detail.timeline" :key="index" class="match-heading">
            <span>{{ claimEventLabel(event) }}</span>
            <time :datetime="event.createdAt" class="muted">{{ formatTime(event.createdAt) }}</time>
          </li>
        </ol>
      </GlassSurface>
    </template>

    <dialog ref="dialog" class="item-dialog glass-surface glass-surface--raised" aria-labelledby="claim-confirmation" @cancel.prevent="close">
      <form v-if="selection" @submit.prevent="submit">
        <h2 id="claim-confirmation">{{ claimActionLabels[selection] }}</h2>
        <p>{{ confirmations[selection] }}</p>
        <label v-if="selection === 'REJECT'" class="item-field">
          拒绝理由
          <textarea v-model="reason" rows="3" maxlength="400" required :readonly="submitting || uncertain" />
        </label>
        <p v-if="actionError" class="error-banner" role="alert">{{ actionError }}</p>
        <div class="match-actions">
          <button type="button" class="button secondary" :disabled="submitting || uncertain" @click="close">
            取消
          </button>
          <button
            v-if="actionError"
            type="button"
            class="button secondary"
            :disabled="submitting"
            @click="checkResult"
          >
            刷新详情
          </button>
          <button v-if="!needsRefresh" type="submit" class="button primary" :disabled="submitting">
            {{ submitting ? '正在提交…' : uncertain ? '原样重试' : '确认' }}
          </button>
        </div>
      </form>
    </dialog>
  </section>
</template>

<style scoped>
.claim-text {
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}
</style>
