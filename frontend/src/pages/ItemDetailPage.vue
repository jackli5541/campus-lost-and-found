<script setup lang="ts">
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
const previous = window.history.state?.back
const listPaths = ['/map', '/me/items', '/me/comments']
const fromReport = typeof previous === 'string' && /^\/me\/reports\/[^/]+$/.test(previous)
const back = fromReport || listPaths.includes(previous) ? previous : '/items'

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
    <q-btn flat color="primary" icon="arrow_back" label="返回列表" class="page-back" :to="back" />
    <q-card v-if="failure" flat bordered class="state-card">
      <h1 v-if="unavailable">{{ failure }}</h1>
      <p v-else role="alert">{{ failure }}</p>
      <q-btn v-if="!unavailable" outline color="primary" label="重试" @click="load" />
    </q-card>
    <q-card v-else-if="preview" flat bordered tag="article" class="detail-card item-detail-hero">
      <div class="detail-image" :data-shared-photo="id" :style="sharedItemStyle(id, 'photo')">
        <ItemPhoto :src="preview.coverUrl" :alt="preview.name" eager />
      </div>
      <q-card-section class="detail-info">
        <div class="item-meta"><ItemStatus :status="preview.status" /><span v-if="detail?.category">{{ detail.category.label }}</span></div>
        <h1 class="shared-item-title" :style="sharedItemStyle(id, 'title')">{{ preview.name }}</h1>
        <p class="item-meta">{{ preview.publisher.nickname }} · {{ formatTime(preview.publishedAt) }} 发布</p>
        <p class="detail-description">{{ preview.publicDescription }}</p>
        <template v-if="detail">
          <div v-if="detail.publicTags.length" class="item-tags">
          <q-chip v-for="tag in detail.publicTags" :key="tag" dense outline color="primary">{{ tag }}</q-chip>
        </div>
        <dl class="detail-facts">
          <div><dt>拾获区域</dt><dd>{{ detail.area?.label ?? '未标注' }}</dd></div>
          <div><dt>拾获时间</dt><dd>{{ detail.foundStartAt && detail.foundEndAt
            ? formatTime(detail.foundStartAt) + ' 至 ' + formatTime(detail.foundEndAt) : '未知' }}</dd></div>
        </dl>
        <q-btn v-if="auth.profile?.id === detail.publisher.id" unelevated color="primary" icon="edit" label="编辑拾获物"
          :to="{ name: 'item-edit', params: { id: detail.id } }" />
        <q-btn v-else outline color="primary" icon="forum" :disabled="openingConversation || auth.status === 'unknown'"
          :label="openingConversation ? '正在打开会话…' : '给发布者留言'" @click="openConversation" />
        <q-btn v-if="auth.profile?.id === detail.publisher.id" outline color="primary" label="查看认领申请"
          :to="{ name: 'item-claims', params: { id: detail.id } }" />
        <q-btn v-else-if="detail.status === 'OPEN' && auth.status !== 'unknown'" unelevated color="primary" label="申请认领"
          :to="{ name: 'claim-apply', params: { id: detail.id } }" />
        <q-banner v-if="conversationError" dense class="error-banner" role="alert">{{ conversationError }}</q-banner>
        </template>
        <ListLoading v-else label="正在加载拾获物详情" :rows="1" />
      </q-card-section>
    </q-card>
    <ListLoading v-else-if="loading" label="正在加载拾获物" :rows="1" />
    <ItemComments v-if="detail && !failure" :item-id="detail.id" @removed="showRemoved" />
  </section>
</template>