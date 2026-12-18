<script setup lang="ts">
import PageBack from '../components/PageBack.vue'
import { onMounted, ref } from 'vue'
import ListLoading from '../components/ListLoading.vue'
import { useCursorPage } from '../composables/useCursorPage'
import { errorMessage } from '../services/api'
import { formatTime } from '../services/items'
import { socialApi, type OwnComment } from '../services/social'
import { useAuthStore } from '../stores/auth'

const auth = useAuthStore()
const search = ref('')
const activeSearch = ref('')
const searchError = ref('')
const deleteError = ref('')
const deleting = ref(false)
const selected = ref<OwnComment>()
const confirmation = ref(false)
const { entries, nextCursor, loading, loaded, failure, load, loadMore, retry } = useCursorPage(
  cursor => auth.withSession(() => socialApi.ownComments(activeSearch.value, cursor)),
)

function searchComments() {
  if (loading.value) {
    return
  }
  const query = search.value.trim()
  searchError.value = ''
  if ([...query].length > 100) {
    searchError.value = '搜索关键词最多 100 个字符'
    return
  }
  activeSearch.value = query
  void load()
}

function confirmDelete(comment: OwnComment) {
  selected.value = comment
  deleteError.value = ''
  confirmation.value = true
}

async function deleteComment() {
  const comment = selected.value
  if (!comment || deleting.value) {
    return
  }
  deleting.value = true
  deleteError.value = ''
  try {
    await auth.withSession(csrf => socialApi.deleteComment(comment.id, csrf))
    entries.value = entries.value.filter(entry => entry.id !== comment.id)
    confirmation.value = false
  } catch (error) {
    deleteError.value = errorMessage(error)
  } finally {
    deleting.value = false
  }
}

onMounted(() => load())
</script>

<template>
  <section class="social-page">
    <PageBack fallback="/me" />
    <h1>我的评论</h1>
    <q-form class="card social-panel glass-surface" role="search" @submit.prevent="searchComments">
      <div class="styled-search">
        <q-input v-model="search" outlined dense type="search" label="搜索评论" placeholder="评论正文或物品名称"
          :error="!!searchError" :error-message="searchError" hide-bottom-space>
          <template #prepend><q-icon name="search" /></template>
        </q-input>
        <q-btn unelevated color="primary" type="submit" label="搜索" :disabled="loading" />
      </div>
    </q-form>
    <q-list v-if="entries.length" bordered separator class="card comments-list glass-surface refreshable-results" :aria-busy="loading" :inert="loading">
      <q-slide-item v-for="comment in entries" :key="comment.id" right-color="negative"
        @right="({ reset }) => { reset(); confirmDelete(comment) }">
        <template #right><q-icon name="delete_outline" class="q-mr-sm" />删除</template>
        <q-item class="comment-row">
          <q-item-section>
            <q-btn flat no-caps color="primary" align="left" class="comment-target"
              :to="{ name: 'item-detail', params: { id: comment.item.id } }"
              :label="(comment.item.removed ? '拾获物已下架' : comment.item.name) ?? '拾获物'" />
            <p class="social-body">{{ comment.body }}</p>
            <div class="social-meta"><time :datetime="comment.createdAt">{{ formatTime(comment.createdAt) }}</time></div>
          </q-item-section>
          <q-item-section side>
            <q-btn flat round color="negative" icon="delete_outline" aria-label="删除这条评论" @click="confirmDelete(comment)" />
          </q-item-section>
        </q-item>
      </q-slide-item>
    </q-list>

    <ListLoading v-if="loading && !loaded" label="正在加载评论" />
    <q-card v-else-if="!entries.length && !failure" flat bordered class="state-card glass-surface refreshable-results" :aria-busy="loading">
      <q-icon name="chat_bubble_outline" size="28px" color="primary" /><p>没有符合条件的评论。</p>
    </q-card>
    <q-banner v-if="failure" dense class="error-banner" role="alert">
      {{ failure }}
      <template #action><q-btn flat color="negative" label="重试" @click="retry" /></template>
    </q-banner>
    <q-btn v-else-if="nextCursor" outline color="primary" class="list-more" label="加载更多评论" :disable="loading" @click="loadMore" />

    <q-dialog v-model="confirmation" :persistent="deleting" aria-labelledby="delete-comment-heading">
      <q-card class="confirm-card glass-surface glass-surface--raised">
        <q-form @submit.prevent="deleteComment">
          <q-card-section>
            <h2 id="delete-comment-heading">删除这条评论？</h2>
            <p class="page-copy">删除后，评论将从拾获物详情中移除。</p>
            <q-banner v-if="deleteError" dense class="error-banner q-mt-sm" role="alert">{{ deleteError }}</q-banner>
          </q-card-section>
          <q-card-actions align="right">
            <q-btn flat color="secondary" label="取消" autofocus :disabled="deleting" @click="confirmation = false" />
            <q-btn unelevated color="negative" type="submit" :disabled="deleting" :label="deleting ? '删除中…' : '确认删除'" />
          </q-card-actions>
        </q-form>
      </q-card>
    </q-dialog>
  </section>
</template>

<style scoped>
.comments-list { overflow: hidden; }
.comment-row { background: var(--surface); padding: 8px 12px 12px 16px; }
.comment-target { justify-self: start; align-self: start; max-width: 100%; padding-inline: 0; text-align: left; overflow-wrap: anywhere; }
.comment-row .social-body { margin: 0 0 8px; }
</style>
