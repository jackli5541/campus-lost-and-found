<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { RouterLink } from 'vue-router'
import ItemPhoto from '../../components/ItemPhoto.vue'
import { useCursorPage } from '../../composables/useCursorPage'
import { itemApi, type Area, type Category } from '../../services/items'
import { errorMessage } from '../../services/api'
import { lostDate, noticeApi, type NoticeFilters } from '../../services/notices'

const filters = reactive<NoticeFilters>({ q: '', areaId: null, categoryId: null })
const applied = reactive<NoticeFilters>({ ...filters })
const categories = ref<Category[]>([])
const areas = ref<Area[]>([])
const catalogError = ref('')
const { entries, nextCursor, loading, loaded, failure, load, loadMore, retry } = useCursorPage(cursor => noticeApi.list(applied, cursor))
async function loadCatalog() {
  catalogError.value = ''
  try { [categories.value, areas.value] = await Promise.all([itemApi.categories(), itemApi.areas()]) }
  catch (e) { catalogError.value = errorMessage(e) }
}
function search() {
  if (loading.value) return
  Object.assign(applied, { ...filters, q: filters.q.trim() })
  void load()
}
function reset() {
  Object.assign(filters, { q: '', areaId: null, categoryId: null })
  search()
}
onMounted(() => { void loadCatalog(); void load() })
</script>

<template>
  <section class="notice-page">
    <div class="notice-hero">
      <div class="hero-copy"><span class="notice-overline"><q-icon name="campaign" size="18px" /> 校园互助</span>
        <h1>寻物启事</h1>
        <p>看看同学们正在寻找什么。知道物品下落，可以直接在站内提供线索。</p>
      </div>
      <RouterLink class="button primary" :to="{ name: 'report-new', query: { notice: '1' } }"><q-icon name="add" size="20px" /> 发布寻物启事</RouterLink>
    </div>
    <form class="card notice-filters glass-surface" @submit.prevent="search">
      <label class="notice-search"><q-icon name="search" size="21px" /><input v-model="filters.q" placeholder="搜索物品、地点或特征" aria-label="搜索寻物启事" maxlength="100" /></label>
      <select v-model="filters.categoryId" aria-label="物品分类"><option :value="null">全部分类</option><option v-for="c in categories" :key="c.id" :value="c.id">{{ c.label }}</option></select>
      <select v-model="filters.areaId" aria-label="校园区域"><option :value="null">全部区域</option><option v-for="a in areas" :key="a.id" :value="a.id">{{ a.label }}</option></select>
      <button type="submit" class="button primary" :disabled="loading">搜索</button>
      <button type="button" class="button secondary" :disabled="loading" @click="reset">重置</button>
      <p v-if="catalogError" role="alert" class="notice-error">{{ catalogError }} <button type="button" class="link-button" @click="loadCatalog">重试筛选项</button></p>
    </form>
    <div class="notice-grid refreshable-results" :aria-busy="loading && loaded">
      <RouterLink v-for="notice in entries" :key="notice.id" :to="{ name: 'notice-detail', params: { id: notice.id } }" class="card notice-tile glass-surface">
        <div class="notice-tile-top"><span class="notice-marker"><q-icon name="find_in_page" size="23px" /></span><span class="notice-status">寻找中</span></div>
        <h2>{{ notice.title }}</h2>
        <ItemPhoto v-if="notice.photoUrl" :src="notice.photoUrl" :alt="notice.title + '的照片'" class="notice-tile-photo" />
        <p class="notice-summary">{{ notice.description }}</p>
        <div class="notice-meta"><q-icon name="location_on" size="17px" />{{ notice.area.label }}</div>
        <div class="notice-meta"><q-icon name="event" size="17px" />{{ lostDate(notice.lostFromDate, notice.lostToDate) }}</div>
        <div class="notice-tags"><span>{{ notice.category.label }}</span><span v-for="tag in notice.publicTags" :key="tag">{{ tag }}</span></div>
        <div class="notice-tile-footer"><span>{{ notice.publisher.nickname }}</span><span>查看启事 <q-icon name="arrow_forward" size="15px" /></span></div>
      </RouterLink>
    </div>
    <p v-if="loading && !loaded" class="card state-card glass-surface" role="status">正在加载寻物启事…</p>
    <div v-if="failure" class="card state-card glass-surface"><p role="alert">{{ failure }}</p><button type="button" class="button secondary" @click="retry">重试</button></div>
    <div v-if="loaded && !failure && !entries.length" class="card notice-empty glass-surface">
      <q-icon name="inventory_2" size="48px" /><h2>暂未找到寻物启事</h2>
      <p>试试其他搜索词，或者发布自己的寻物启事。</p>
      <button type="button" class="button secondary" @click="reset">查看全部</button>
    </div>
    <button v-if="nextCursor && !failure" type="button" class="button secondary notice-more" :disabled="loading" @click="loadMore">{{ loading ? '加载中…' : '加载更多' }}</button>
  </section>
</template>

<style scoped src="./notices.css"></style>
