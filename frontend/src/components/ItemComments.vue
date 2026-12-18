<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'
import { useCursorPage } from '../composables/useCursorPage'
import { ApiError, errorMessage } from '../services/api'
import { formatTime } from '../services/items'
import { socialApi } from '../services/social'
import { useAuthStore } from '../stores/auth'
import ListLoading from './ListLoading.vue'
import SocialAvatar from './SocialAvatar.vue'

const props = defineProps<{ itemId: string }>()
const emit = defineEmits<{ removed: [] }>()
const auth = useAuthStore()
const route = useRoute()
const draft = ref('')
const posting = ref(false)
const postError = ref('')
const { entries, nextCursor, loading, loaded, failure, load, loadMore, retry } = useCursorPage(async (cursor) => {
  try {
    return await socialApi.comments(props.itemId, cursor)
  } catch (error) {
    checkRemoved(error)
    throw error
  }
})

function checkRemoved(error: unknown) {
  if (error instanceof ApiError && error.status === 410) {
    emit('removed')
  }
}

async function postComment() {
  if (posting.value) {
    return
  }
  const body = draft.value.trim()
  postError.value = ''
  if (!body || [...body].length > 300) {
    postError.value = '评论须为 1～300 个字符'
    return
  }
  posting.value = true
  try {
    const comment = await auth.withSession(csrf => socialApi.postComment(props.itemId, body, csrf))
    entries.value = [comment, ...entries.value.filter(entry => entry.id !== comment.id)]
    draft.value = ''
  } catch (error) {
    checkRemoved(error)
    postError.value = errorMessage(error)
  } finally {
    posting.value = false
  }
}

onMounted(() => load())
</script>

<template>
  <q-card flat bordered tag="section" class="social-panel glass-surface" aria-labelledby="item-comments-heading">
    <h2 id="item-comments-heading">评论</h2>

    <q-form v-if="auth.status === 'user'" class="social-form" @submit.prevent="postComment">
      <q-input v-model="draft" outlined type="textarea" rows="3" label="发表评论" :disable="posting"
        :error="!!postError" :error-message="postError" hide-bottom-space />
      <q-btn unelevated color="primary" type="submit" :disabled="posting || loading" :label="posting ? '发布中…' : '发布评论'" />
    </q-form>
    <q-btn v-else outline color="primary" label="登录后评论" :to="{ name: 'login', query: { next: route.fullPath } }" />

    <q-list v-if="entries.length" separator class="refreshable-results" :aria-busy="loading">
      <q-item v-for="comment in entries" :key="comment.id" class="comment-row">
        <q-item-section avatar><SocialAvatar :person="comment.author" /></q-item-section>
        <q-item-section>
          <q-item-label class="social-meta">
            <strong>{{ comment.author.nickname }}</strong>
            <time :datetime="comment.createdAt">{{ formatTime(comment.createdAt) }}</time>
          </q-item-label>
          <p class="social-body">{{ comment.body }}</p>
        </q-item-section>
      </q-item>
    </q-list>
    <ListLoading v-if="loading && !loaded" label="正在加载评论" :rows="1" />
    <p v-else-if="!entries.length && !failure" class="muted">暂无评论。</p>
    <q-banner v-if="failure" dense class="error-banner" role="alert">
      {{ failure }}
      <template #action><q-btn flat color="negative" label="重试" @click="retry" /></template>
    </q-banner>
    <q-btn v-else-if="nextCursor" outline color="primary" label="加载更多评论" :disable="loading" @click="loadMore" />
  </q-card>
</template>

<style scoped>
.comment-row { align-items: start; padding-inline: 0; }
</style>
