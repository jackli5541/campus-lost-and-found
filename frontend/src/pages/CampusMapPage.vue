<script setup lang="ts">
import { computed, onMounted, onBeforeUnmount, ref, watch } from 'vue'
import AMapLoader from '@amap/amap-jsapi-loader'
import { itemApi, type ItemCard, type Category, formatTime } from '../services/items'
import { noticeApi, type PublicNotice } from '../services/notices'
import { errorMessage } from '../services/api'

type Point = { id: string; type: 'lost' | 'found'; title: string; text: string; latitude: number; longitude: number; href: string; image?: string; categoryId?: number | null; publishedAt: string }
const points = ref<Point[]>([])
const filter = ref<'all' | 'lost' | 'found'>('all')
const category = ref<number | null>(null)
const categories = ref<Category[]>([])
const filtered = computed(() => points.value.filter(p => (filter.value === 'all' || p.type === filter.value) && (category.value === null || p.categoryId === category.value)))
const selected = ref<Point>()
const container = ref<HTMLDivElement>()
const loading = ref(true)
const failure = ref('')
const mapFailure = ref(false)
const key = import.meta.env.VITE_AMAP_KEY?.trim()
let sdk: typeof AMap
let map: AMap.Map | undefined
let markers: AMap.Marker[] = []
let disposed = false
let timer: number | undefined

function refresh() {
  if (!map) return
  map.remove(markers)
  markers = filtered.value.map(p => {
    const button = document.createElement('button')
    button.type = 'button'
    button.textContent = p.type === 'lost' ? '失' : '拾'
    button.title = p.title
    button.setAttribute('aria-label', p.title)
    Object.assign(button.style, { color: 'white', background: p.type === 'lost' ? '#c63842' : '#2078b7', border: '2px solid white', borderRadius: '50%', width: '36px', height: '36px', fontWeight: 'bold', cursor: 'pointer', boxShadow: '0 2px 6px #0004' })
    button.addEventListener('click', e => { e.stopPropagation(); selected.value = p })
    return new sdk.Marker({ position: [p.longitude, p.latitude], content: button, anchor: 'center', bubble: false })
  })
  if (markers.length) map.add(markers)
}
watch(filtered, () => { selected.value = undefined; refresh() })

async function load() {
  loading.value = true
  failure.value = ''
  try {
    const found: ItemCard[] = [], lost: PublicNotice[] = []
    const collectFound = async () => { let cursor: string | null = null; do { const page = await itemApi.list({ q: '', areaId: null }, cursor, 50); found.push(...page.items); cursor = page.nextCursor } while (cursor && !disposed) }
    const collectLost = async () => { let cursor: string | undefined; do { const page = await noticeApi.list({ q: '', categoryId: null, areaId: null }, cursor); lost.push(...page.items); cursor = page.nextCursor ?? undefined } while (cursor && !disposed) }
    await Promise.all([collectFound(), collectLost()])
    if (disposed) return
    points.value = [
      ...found.filter(p => p.status === 'OPEN' && p.latitude != null && p.longitude != null).map(p => ({ id: p.id, type: 'found' as const, title: p.name, text: p.description, latitude: p.latitude!, longitude: p.longitude!, href: '/items/' + p.id, image: p.coverUrl, categoryId: p.categoryId, publishedAt: p.publishedAt })),
      ...lost.filter(p => p.latitude != null && p.longitude != null).map(p => ({ id: p.id, type: 'lost' as const, title: p.title, text: p.description, latitude: p.latitude!, longitude: p.longitude!, href: '/notices/' + p.id, categoryId: p.category.id, publishedAt: p.publishedAt })),
    ]
    refresh()
  } catch (e) { failure.value = errorMessage(e) }
  finally { loading.value = false }
}

onMounted(async () => {
  void load()
  void itemApi.categories().then(value => { categories.value = value }).catch(() => {})
  if (!key) { mapFailure.value = true; return }
  timer = window.setTimeout(() => { mapFailure.value = true }, 12000)
  try {
    Object.assign(window, { _AMapSecurityConfig: { serviceHost: window.location.origin + '/_AMapService' } })
    sdk = await AMapLoader.load({ key, version: '2.0' })
    if (disposed || !container.value) return
    map = new sdk.Map(container.value, { center: [120.7048, 27.9249], zoom: 16, viewMode: '2D' })
    map.on('complete', () => { window.clearTimeout(timer); mapFailure.value = false; refresh() })
    refresh()
  } catch { if (!disposed) mapFailure.value = true }
})
onBeforeUnmount(() => { disposed = true; window.clearTimeout(timer); map?.destroy() })
function choose(p: Point) { selected.value = p; map?.panTo([p.longitude, p.latitude]) }
</script>

<template>
  <section class="campus-map-page">
    <h1>校园失物招领地图</h1>
    <p class="muted">查看同学们标记的实际遗失和拾获地点。</p>
    <div class="map-filters">
      <q-btn v-for="option in [{ value: 'all', label: '全部' }, { value: 'lost', label: '遗失' }, { value: 'found', label: '拾获' }] as const" :key="option.value" :outline="filter !== option.value" :unelevated="filter === option.value" color="primary" :label="option.label" @click="filter = option.value" />
    </div>
    <q-select v-model="category" outlined dense label="物品类别" :options="[{ id: null, label: '全部类别' }, ...categories]" option-value="id" option-label="label" emit-value map-options />
    <div class="map-legend"><span>🔴 遗失</span><span>🔵 拾获</span><span>{{ filtered.length }} 个标记</span></div>
    <div ref="container" class="campus-map-canvas" aria-label="失物招领标记地图" />
    <p v-if="mapFailure" role="alert" class="error-banner">地图暂不可用，仍可浏览下方已标记的公开信息。</p>
    <p v-if="loading" role="status">正在加载标记…</p>
    <div v-if="failure" role="alert">{{ failure }} <q-btn flat label="重试" @click="load" /></div>
    <q-card v-if="selected" flat bordered class="point-detail">
      <q-card-section>
        <img v-if="selected.image" :src="selected.image" alt="" />
        <strong>{{ selected.type === 'lost' ? '遗失' : '拾获' }} · {{ selected.title }}</strong>
        <p>{{ selected.text }}</p>
        <p class="muted">{{ formatTime(selected.publishedAt) }}</p>
        <q-btn color="primary" unelevated label="查看详情" :to="selected.href" />
      </q-card-section>
    </q-card>
    <p v-if="!loading && !failure && !filtered.length" class="muted">暂无带有实际坐标的公开信息。</p>
    <q-list v-if="filtered.length" bordered separator>
      <q-item v-for="p in filtered" :key="p.type + p.id" clickable @click="choose(p)">
        <q-item-section avatar><q-icon name="location_on" :color="p.type === 'lost' ? 'negative' : 'primary'" /></q-item-section>
        <q-item-section>{{ p.title }}<q-item-label caption>{{ p.type === 'lost' ? '遗失' : '拾获' }}</q-item-label></q-item-section>
        <q-item-section side><q-btn flat round icon="chevron_right" :to="p.href" :aria-label="'查看' + p.title" @click.stop /></q-item-section>
      </q-item>
    </q-list>
  </section>
</template>
<style scoped>
.campus-map-page { display: grid; gap: 12px; }
.campus-map-page h1,.campus-map-page p { margin: 0; }
.campus-map-canvas { height: min(58vh, 560px); min-height: 300px; background: #eef2ed; border-radius: 14px; overflow: hidden; border: 1px solid #d5ded5; }
.map-filters,.map-legend { display: flex; gap: 12px; flex-wrap: wrap; align-items: center; }
.map-legend { font-size: .875rem; }
.point-detail img { float: right; object-fit: cover; width: 88px; height: 88px; border-radius: 8px; margin-left: 12px; }
.point-detail p { margin: 8px 0; overflow-wrap: anywhere; }
</style>
