<script setup lang="ts">
import PageBack from '../components/PageBack.vue'
import GlassSurface from '../components/GlassSurface.vue'
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { sharedItemStyle } from '../features/item-browse/itemTransitions'
import { useItemFeed } from '../stores/itemFeed'
import { useAssistantStore } from '../features/assistant/assistantStore'
import ItemComments from '../components/ItemComments.vue'
import ListLoading from '../components/ListLoading.vue'
import ItemPhoto from '../components/ItemPhoto.vue'
import ItemStatus from '../components/ItemStatus.vue'
import { errorMessage, ApiError } from '../services/api'
import { formatTime, itemApi, type ItemDetail } from '../services/items'
import { socialApi } from '../services/social'
import { useAuthStore } from '../stores/auth'

const props = defineProps<{ id: string }>()
const auth = useAuthStore()
const route = useRoute()
const router = useRouter()
const assistant = useAssistantStore()
const openingConversation = ref(false)
const conversationError = ref('')
const detail = ref<ItemDetail>()
const loading = ref(true)
const failure = ref('')
const unavailable = ref(false)
const arrivingCard = useItemFeed().items.find(item => item.id === props.id)
const preview = computed(() => detail.value ?? (loading.value ? arrivingCard : undefined))

async function load() {
  loading.value = true
  failure.value = ''
  try {
    detail.value = await itemApi.detail(props.id)
  } catch (error) {
    failure.value = errorMessage(error)
    unavailable.value = error instanceof ApiError && (error.status === 404 || error.status === 410)
  } finally {
    loading.value = false
  }
}

function showRemoved() {
  detail.value = undefined
  unavailable.value = true
  failure.value = '这条拾获物信息已下架'
}

async function openConversation() {
  const item = detail.value
  const publisher = item?.publisher
  if (!item || !publisher || openingConversation.value) {
    return
  }
  if (auth.status !== 'user') {
    await router.push({ name: 'login', query: { next: route.fullPath } })
    return
  }
  openingConversation.value = true
  conversationError.value = ''
  try {
    const conversation = await auth.withSession(csrf => socialApi.startConversation(publisher.id, csrf))
    if (route.name === 'item-detail' && route.params.id === props.id) {
      await router.push({
        name: 'conversation', params: { id: conversation.id },
        state: { itemOrigin: { id: item.id, name: item.name, coverUrl: item.coverUrl } },
      })
    }
  } catch (error) {
    conversationError.value = errorMessage(error)
  } finally {
    openingConversation.value = false
  }
}

watch(detail, item => {
  if (route.name === 'item-detail' && route.params.id === props.id) {
    assistant.publicItem = item ? { id: item.id, title: item.name } : undefined
  }
})
onBeforeUnmount(() => {
  if (assistant.publicItem?.id === props.id) assistant.publicItem = undefined
})
onMounted(load)
</script>

<template>
  <section class="item-detail">
    <PageBack v-if="!preview || failure" fallback="/items" />
    <q-card v-if="failure" flat bordered class="state-card glass-surface">
      <h1 v-if="unavailable">{{ failure }}</h1>
      <p v-else role="alert">{{ failure }}</p>
      <q-btn v-if="!unavailable" outline color="primary" label="重试" @click="load" />
    </q-card>
    <article v-else-if="preview" class="detail-card item-detail-hero">
      <div class="detail-photo-stage">
        <div class="detail-image" :data-shared-photo="id" :style="sharedItemStyle(id, 'photo')">
          <ItemPhoto :src="preview.coverUrl" :alt="preview.name" eager />
        </div>
        <PageBack fallback="/items" />
      </div>
      <div class="detail-info">
        <div class="item-meta"><ItemStatus :status="preview.status" /><span v-if="detail?.category">{{ detail.category.label }}</span></div>
        <h1 class="shared-item-title" :style="sharedItemStyle(id, 'title')">{{ preview.name }}</h1>
        <p class="item-meta">{{ preview.publisher.nickname }} · {{ formatTime(preview.publishedAt) }} 发布</p>
        <p class="detail-description">{{ detail?.description ?? preview.publicDescription }}</p>
        <template v-if="detail">
          <div v-if="detail.publicTags.length" class="item-tags">
          <q-chip v-for="tag in detail.publicTags" :key="tag" dense outline color="primary">{{ tag }}</q-chip>
        </div>
        <GlassSurface class="detail-facts-surface">
        <dl class="detail-facts">
          <div><dt>拾获区域</dt><dd>{{ detail.area?.label ?? '未标注' }}</dd></div>
          <div><dt>拾获时间</dt><dd>{{ detail.foundStartAt && detail.foundEndAt
            ? formatTime(detail.foundStartAt) + ' 至 ' + formatTime(detail.foundEndAt) : '未知' }}</dd></div>
          <div><dt>领取地点</dt><dd>{{ detail.pickupPlace || '未标注' }}</dd></div>
          <div v-if="detail.contactLabel"><dt>站内联系人</dt><dd>{{ detail.publisher.nickname }}（{{ detail.contactLabel }}）</dd></div>
        </dl>
        </GlassSurface>
        <q-btn v-if="auth.profile?.id === detail.publisher.id" unelevated color="primary" icon="edit" label="编辑拾获物"
          :to="{ name: 'item-edit', params: { id: detail.id } }" />
        <q-btn v-else outline color="primary" icon="forum" :disabled="openingConversation || auth.status === 'unknown'"
          :label="openingConversation ? '正在打开会话…' : '给发布者留言'" @click="openConversation" />
        <q-btn v-if="auth.profile?.id === detail.publisher.id" outline color="primary" label="查看认领申请"
          :to="{ name: 'item-claims', params: { id: detail.id } }" />
        <q-btn v-else-if="detail.status === 'OPEN' && auth.status !== 'unknown'" unelevated color="primary" label="这是我的，申请认领" class="detail-claim"
          :to="{ name: 'claim-apply', params: { id: detail.id } }" />
        <q-banner v-if="conversationError" dense class="error-banner" role="alert">{{ conversationError }}</q-banner>
        </template>
        <ListLoading v-else label="正在加载拾获物详情" :rows="1" />
      </div>
    </article>
    <ListLoading v-else-if="loading" label="正在加载拾获物" :rows="1" />
    <ItemComments v-if="detail && !failure" :item-id="detail.id" @removed="showRemoved" />
  </section>
</template>

<style scoped>
.item-detail { gap: 20px; }
.item-detail-hero { display: grid; grid-template-columns: minmax(0, 1fr); overflow: visible; gap: 0; }
.detail-photo-stage { position: relative; background: rgb(255 255 255 / 34%); border-radius: 26px; overflow: hidden; }
.item-detail-hero .detail-image { height: clamp(240px, 95vw, 400px); min-height: 0; background: transparent; padding: 24px; }
.detail-image :deep(.q-img) { width: 100%; height: 100%; }
.detail-image :deep(.photo-placeholder) { background: transparent; }
.detail-photo-stage .page-back { position: absolute; z-index: 1; top: 14px; left: 14px; }
.detail-info { gap: 14px; padding: 20px 0 4px; }
.detail-info h1 { font-size: 30px; font-weight: 700; line-height: 1.3; }
.detail-info :deep(.item-status) { color: var(--glass-accent); background: transparent; padding: 0; min-height: 22px; font-weight: 600; }
.detail-info :deep(.item-status.claimed) { color: var(--claimed-ink); }
.detail-facts-surface { --glass-radius: 18px; padding: 0 16px; }
.detail-facts { padding: 0; border: 0; gap: 0; font-size: 15px; }
.detail-facts > div { padding-block: 14px; gap: 12px; grid-template-columns: max-content minmax(0, 1fr); }
.detail-facts > div + div { border-top: 1px solid rgb(29 29 31 / 10%); }
.detail-facts dd { text-align: right; overflow-wrap: anywhere; }
.detail-info > .q-btn { justify-self: stretch; min-height: 46px; }
.detail-info > .detail-claim { min-height: 52px; border-radius: 26px; font-size: 17px; }
@media (min-width: 850px) { .item-detail-hero { grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 24px; align-items: start; } .detail-info { padding-top: 0; } }
</style>
