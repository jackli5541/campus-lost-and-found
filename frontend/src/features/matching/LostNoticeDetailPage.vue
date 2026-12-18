<script setup lang="ts">
import GlassSurface from '../../components/GlassSurface.vue'
import { onMounted, ref } from 'vue'
import { RouterLink, useRoute, useRouter } from 'vue-router'
import PageBack from '../../components/PageBack.vue'
import ItemPhoto from '../../components/ItemPhoto.vue'
import { errorMessage } from '../../services/api'
import { lostDate, noticeApi, type PublicNotice } from '../../services/notices'
import { socialApi } from '../../services/social'
import { useAuthStore } from '../../stores/auth'
import { formatTime } from '../../services/items'

const props = defineProps<{ id: string }>()
const auth = useAuthStore()
const route = useRoute()
const router = useRouter()
const notice = ref<PublicNotice>()
const loading = ref(true)
const failure = ref('')
const contacting = ref(false)
const contactError = ref('')
async function load() {
  loading.value = true; failure.value = ''
  try { notice.value = await noticeApi.detail(props.id) }
  catch (e) { notice.value = undefined; failure.value = errorMessage(e) }
  finally { loading.value = false }
}
async function contact() {
  if (!notice.value || contacting.value) return
  if (auth.status !== 'user') { await router.push({ name: 'login', query: { next: route.fullPath } }); return }
  if (auth.profile?.id === notice.value.publisher.id) return
  contacting.value = true; contactError.value = ''
  try {
    // Recheck visibility before using the published contact identity.
    const current = await noticeApi.detail(props.id)
    const conversation = await auth.withSession(csrf => socialApi.startConversation(current.publisher.id, csrf))
    await router.push({ name: 'conversation', params: { id: conversation.id },
      state: { noticeOrigin: { id: current.id, title: current.title } } })
  } catch (e) { contactError.value = errorMessage(e) }
  finally { contacting.value = false }
}
onMounted(load)
</script>

<template>
  <section class="notice-page notice-detail">
    <PageBack :fallback="{ name: 'notices' }" />
    <p v-if="loading" class="card state-card glass-surface" role="status">正在加载启事…</p>
    <div v-else-if="failure" class="card state-card glass-surface"><p role="alert">{{ failure }}</p><button class="button secondary" @click="load">重试</button><RouterLink :to="{ name: 'notices' }">返回寻物列表</RouterLink></div>
    <template v-else-if="notice">
      <GlassSurface as="article" class="notice-detail-card">
        <div class="notice-tile-top"><span class="notice-overline"><q-icon name="campaign" size="22px" /> 寻物启事</span><span class="notice-status">寻找中</span></div>
        <h1>{{ notice.title }}</h1>
        <p class="notice-publisher">{{ notice.publisher.nickname }} · {{ formatTime(notice.publishedAt) }} 发布</p>
        <ItemPhoto v-if="notice.photoUrl" :src="notice.photoUrl" alt="寻物物品照片" class="notice-detail-photo" eager />
        <div class="notice-fact-grid">
          <div><span>物品分类</span><strong>{{ notice.category.label }}</strong></div>
          <div><span>遗失区域</span><strong>{{ notice.area.label }}</strong></div>
          <div><span>遗失日期</span><strong>{{ lostDate(notice.lostFromDate, notice.lostToDate) }}</strong></div>
        </div>
        <h2>公开说明</h2>
        <p class="notice-description">{{ notice.description }}</p>
        <div class="notice-tags"><span v-for="tag in notice.publicTags" :key="tag">{{ tag }}</span></div>
        <div class="notice-contact">
          <div><h2>有相关线索？</h2><p>通过站内留言联系失主，无需公开个人联系方式。</p></div>
          <RouterLink v-if="auth.profile?.id === notice.publisher.id" class="button secondary" :to="{ name: 'my-reports' }">管理我的寻物</RouterLink>
          <button v-else type="button" class="button primary" :disabled="contacting" @click="contact"><q-icon name="chat" size="20px" />{{ contacting ? '正在打开…' : '提供线索' }}</button>
        </div>
        <p v-if="contactError" class="notice-error" role="alert">{{ contactError }}</p>
      </GlassSurface>
    </template>
  </section>
</template>

<style scoped src="./notices.css"></style>
