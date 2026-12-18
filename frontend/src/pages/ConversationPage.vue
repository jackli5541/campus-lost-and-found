<script setup lang="ts">
import PageBack from '../components/PageBack.vue'
import { computed, nextTick, ref, watch } from 'vue'
import ItemPhoto from '../components/ItemPhoto.vue'
import ListLoading from '../components/ListLoading.vue'
import SocialAvatar from '../components/SocialAvatar.vue'
import MessageComposer from '../features/social/MessageComposer.vue'
import { useConversationMessages } from '../features/social/useConversationMessages'
import { formatTime } from '../services/items'
import type { Message } from '../services/social'
import { useAuthStore } from '../stores/auth'

const props = defineProps<{ id: string }>()
const auth = useAuthStore()
const origin = window.history.state?.itemOrigin as { id: string; name: string; coverUrl: string } | undefined
const noticeOrigin = window.history.state?.noticeOrigin as { id: string; title: string } | undefined
const history = ref<HTMLOListElement>()
const { messages, peer, olderCursor, loading, unavailable, loadError, syncError, load, loadOlder, merge, refreshSoon } =
  useConversationMessages(props.id)
const ownMessageIds = computed(() => messages.value
  .filter(message => message.sender.id === auth.profile?.id)
  .map(message => message.clientMsgId))

function scrollToLatest() {
  if (history.value) {
    history.value.scrollTop = history.value.scrollHeight
  }
}

watch(messages, async (updated, previous) => {
  if (!updated.length) {
    return
  }
  const list = history.value
  const nearLatest = !list || list.scrollHeight - list.clientHeight - list.scrollTop < 72
  const latestChanged = updated.at(-1)?.id !== previous.at(-1)?.id
  const prepended = !!previous.length && updated.findIndex(message => message.id === previous[0]?.id) > 0
  if (nearLatest && latestChanged) {
    await nextTick()
    scrollToLatest()
  } else if (list && prepended) {
    const oldHeight = list.scrollHeight
    const oldTop = list.scrollTop
    await nextTick()
    list.scrollTop = oldTop + list.scrollHeight - oldHeight
  }
})

async function onSent(message: Message) {
  merge([message])
  refreshSoon()
  await nextTick()
  scrollToLatest()
}

function retryHistory() {
  if (peer.value && olderCursor.value) {
    void loadOlder()
  } else {
    void load()
  }
}
</script>

<template>
  <section class="social-page thread">
    <q-card flat bordered class="thread-context glass-surface glass-surface--raised">
      <q-toolbar>
        <PageBack :fallback="{ name: 'conversations' }" />
        <SocialAvatar v-if="peer" :person="peer" />
        <q-toolbar-title><h1>{{ peer?.nickname ?? '留言会话' }}</h1></q-toolbar-title>
      </q-toolbar>
      <template v-if="origin && !unavailable">
        <q-separator />
        <q-item clickable role="link" :to="{ name: 'item-detail', params: { id: origin.id } }">
          <q-item-section avatar>
            <div class="origin-photo"><ItemPhoto :src="origin.coverUrl" :alt="origin.name" /></div>
          </q-item-section>
          <q-item-section>
            <q-item-label caption>从这件拾获物进入</q-item-label>
            <q-item-label lines="1">{{ origin.name }}</q-item-label>
          </q-item-section>
          <q-item-section side><q-icon name="chevron_right" /></q-item-section>
        </q-item>
      </template>
      <template v-else-if="noticeOrigin && !unavailable">
        <q-separator />
        <q-item clickable role="link" :to="{ name: 'notice-detail', params: { id: noticeOrigin.id } }">
          <q-item-section avatar><q-icon name="campaign" color="primary" size="28px" /></q-item-section>
          <q-item-section>
            <q-item-label caption>从这条寻物启事进入</q-item-label>
            <q-item-label lines="1">{{ noticeOrigin.title }}</q-item-label>
          </q-item-section>
          <q-item-section side><q-icon name="chevron_right" /></q-item-section>
        </q-item>
      </template>
    </q-card>

    <ListLoading v-if="loading && !peer" label="正在加载留言" :rows="1" />
    <q-banner v-if="loadError" dense class="error-banner" role="alert">
      {{ loadError }}
      <template v-if="!unavailable" #action>
        <q-btn flat color="negative" :disabled="loading" label="重试" @click="retryHistory" />
      </template>
    </q-banner>
    <q-btn v-else-if="olderCursor && !unavailable" outline color="primary" class="thread-retry"
      label="加载更早的留言" :loading="loading" @click="loadOlder" />

    <template v-if="peer && !unavailable">
      <ol v-if="messages.length" ref="history" class="social-list message-history" aria-label="留言记录" :aria-busy="loading" tabindex="0">
        <li v-for="message in messages" :key="message.id">
          <q-chat-message :name="message.sender.nickname" :stamp="formatTime(message.createdAt)"
            :sent="message.sender.id === auth.profile?.id"
            :bg-color="message.sender.id === auth.profile?.id ? 'accent' : 'white'"
            :text-color="message.sender.id === auth.profile?.id ? 'accent-ink' : 'secondary'">
            <div class="message-content">
              <p v-if="message.body" class="social-body">{{ message.body }}</p>
              <a v-if="message.imageUrl" class="message-image-link" :href="message.imageUrl" target="_blank" rel="noopener">
                <q-img :src="message.imageUrl" alt="查看留言图片" fit="contain" />
              </a>
            </div>
          </q-chat-message>
        </li>
      </ol>
      <q-card v-else-if="!loading && !loadError" flat bordered class="state-card glass-surface">
        <q-icon name="forum" size="28px" color="primary" /><p>还没有留言。</p>
      </q-card>
      <p v-if="syncError" class="muted" role="status">{{ syncError }}</p>
      <div class="thread-composer">
        <MessageComposer :conversation-id="id" :confirmed-message-ids="ownMessageIds"
          :initial-draft="noticeOrigin ? '关于你发布的「' + noticeOrigin.title + '」寻物启事，我有一条线索：' : undefined" @sent="onSent" />
      </div>
    </template>
  </section>
</template>

<style scoped>
.thread-context h1 { font-size: 19px; overflow: hidden; text-overflow: ellipsis; }
.origin-photo { width: 40px; height: 40px; border-radius: 8px; overflow: hidden; }
.origin-photo > .q-img { height: 100%; }
.message-history { max-height: min(52vh, 560px); overflow-y: auto; padding: 4px 8px; overscroll-behavior: contain; }
.message-content { display: grid; gap: 8px; }
.message-image-link { display: block; width: min(52vw, 248px); }
.message-image-link .q-img { border-radius: 8px; max-height: 260px; }
</style>
