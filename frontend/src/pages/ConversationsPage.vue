<script setup lang="ts">
import PageBack from '../components/PageBack.vue'
import { onMounted } from 'vue'
import ListLoading from '../components/ListLoading.vue'
import SocialAvatar from '../components/SocialAvatar.vue'
import { useCursorPage } from '../composables/useCursorPage'
import { formatTime } from '../services/items'
import { socialApi } from '../services/social'
import { useAuthStore } from '../stores/auth'

const auth = useAuthStore()
const { entries, nextCursor, loading, loaded, failure, load, loadMore, retry } = useCursorPage(
  cursor => auth.withSession(() => socialApi.conversations(cursor)),
)

onMounted(() => load())
</script>

<template>
  <section class="social-page">
    <PageBack fallback="/me" />
    <div class="social-heading">
      <h1>我的留言</h1>
      <q-btn v-if="entries.length" flat color="primary" icon="sync" label="刷新" :disabled="loading" @click="load()" />
    </div>
    <q-list v-if="entries.length" bordered separator class="card conversation-list glass-surface refreshable-results" :aria-busy="loading">
      <q-item v-for="conversation in entries" :key="conversation.id" clickable role="link"
        :to="{ name: 'conversation', params: { id: conversation.id } }">
        <q-item-section avatar><SocialAvatar :person="conversation.peer" /></q-item-section>
        <q-item-section>
          <q-item-label class="social-meta"><strong>{{ conversation.peer.nickname }}</strong>
            <time :datetime="conversation.updatedAt">{{ formatTime(conversation.updatedAt) }}</time>
          </q-item-label>
          <q-item-label caption lines="1">{{ conversation.lastMessage.body ?? '图片' }}</q-item-label>
        </q-item-section>
        <q-item-section side><q-icon name="chevron_right" size="22px" /></q-item-section>
      </q-item>
    </q-list>
    <q-card v-if="loaded && !entries.length && !failure" flat bordered class="state-card glass-surface refreshable-results" :aria-busy="loading">
      <q-icon name="forum" size="28px" color="primary" /><p>暂无留言会话。</p>
      <q-btn outline color="primary" label="浏览拾获物" :to="{ name: 'items' }" />
      <q-btn flat color="primary" label="刷新会话" :disable="loading" @click="load()" />
    </q-card>
    <ListLoading v-if="loading && !loaded" label="正在加载会话" />
    <q-banner v-if="failure" dense class="error-banner" role="alert">
      {{ failure }}
      <template #action><q-btn flat color="negative" label="重试" @click="retry" /></template>
    </q-banner>
    <q-btn v-else-if="nextCursor" outline color="primary" class="list-more" label="加载更多会话" :disable="loading" @click="loadMore" />
  </section>
</template>

<style scoped>
.conversation-list { overflow: hidden; }
.conversation-list .q-item { min-height: 72px; }
</style>
