<script setup lang="ts">
import { computed, onMounted, onBeforeUnmount, ref, watch } from 'vue'
import AMapLoader from '@amap/amap-jsapi-loader'
import { itemApi, type ItemDetail, type Category, formatTime } from '../services/items'
import { lostDate } from '../services/notices'
import { api, errorMessage } from '../services/api'
import ItemPhoto from '../components/ItemPhoto.vue'
import GlassSurface from '../components/GlassSurface.vue'
import { distanceMeters, locateCurrentPosition, type MapPosition } from '../features/item-browse/mapLocation'

type Point = MapPosition & {
  id: string; type: 'lost' | 'found'; title: string; text: string; href: string
  image?: string; categoryId?: number | null; publishedAt: string
  area?: string; publisher?: string; tags?: string[]; lostPeriod?: string
  lostFromDate?: string | null; lostToDate?: string | null
}
const pointKey = (point: Point) => point.type + ':' + point.id
const campusCenter: [number, number] = [120.7048, 27.9249]
const points = ref<Point[]>([])
const filter = ref<'all' | 'lost' | 'found'>('all')
const presentedFilter = ref(filter.value)
const category = ref<number | null>(null)
const keyword = ref<string | null>('')
const categories = ref<Category[]>([])
const currentLocation = ref<MapPosition>()
const sort = ref<'new' | 'near'>('new')
const locating = ref(false)
const locationMessage = ref('')
const locationError = ref(false)
const categoryName = (id?: number | null) => categories.value.find(c => c.id === id)?.label || '未分类'
const filtered = computed(() => points.value.filter(p => presentedFilter.value === 'all' || p.type === presentedFilter.value))
const truncated = ref(false)
const sorted = computed(() => [...filtered.value].sort((a,b) => sort.value === 'near' && currentLocation.value
  ? distanceMeters(currentLocation.value,a) - distanceMeters(currentLocation.value,b)
  : Date.parse(b.publishedAt) - Date.parse(a.publishedAt)))
const selected = ref<Point>()
const group = ref<Point[]>([])
const detailOpen = ref(false)
const foundDetail = ref<ItemDetail>()
const detailLoading = ref(false)
const detailFailure = ref('')
const container = ref<HTMLDivElement>()
const loading = ref(true)
const hasSnapshot = ref(false)
const failure = ref('')
const ready = ref(false)
const mapFailure = ref(false)
const key = import.meta.env.VITE_AMAP_KEY?.trim()
let sdk: typeof AMap
let map: AMap.Map | undefined
let markers: AMap.Marker[] = []
let locationMarker: AMap.Marker | undefined
let disposed = false
let timer: number | undefined
let detailRequest = 0
let loadTimer: number | undefined
let request: AbortController | undefined
let lastQuery = ''
let viewRevision = 0
const fallbackBounds = { south: 27.89, north: 27.96, west: 120.66, east: 120.75 }
const counts = computed(() => ({
  all: points.value.length,
  lost: points.value.filter(p => p.type === 'lost').length,
  found: points.value.filter(p => p.type === 'found').length,
}))
const filterOptions = [
  { value: 'all', label: '全部' }, { value: 'lost', label: '遗失' }, { value: 'found', label: '拾获' },
] as const
function approximateDistance(point: Point) {
  if (!currentLocation.value) return ''
  const meters = distanceMeters(currentLocation.value, point)
  return meters < 1000 ? `约 ${Math.round(meters)} 米` : `约 ${(meters / 1000).toFixed(1)} 公里`
}
function selectPoint(point: Point) {
  selected.value = point
  foundDetail.value = undefined
  detailFailure.value = ''
  detailLoading.value = point.type === 'found'
  const token = ++detailRequest
  if (point.type === 'found') {
    void itemApi.detail(point.id).then(detail => {
      if (token === detailRequest && !disposed) foundDetail.value = detail
    }).catch(err => {
      if (token === detailRequest && !disposed) detailFailure.value = errorMessage(err)
    }).finally(() => { if (token === detailRequest && !disposed) detailLoading.value = false })
  }
}
function openPoint(point: Point, samePosition: Point[] = [point]) {
  group.value = samePosition
  selectPoint(point)
  detailOpen.value = true
  if (ready.value) map?.panTo([point.longitude, point.latitude])
}
function closeDetails() {
  detailOpen.value = false
  selected.value = undefined
  group.value = []
  ++detailRequest
}
function refresh() {
  if (!map || !ready.value) return
  if (markers.length) map.remove(markers)
  const locations = new Map<string, Point[]>()
  for (const point of filtered.value) {
    const zoom = map.getZoom()
    // Group nearby markers at wider zoom levels; preserve exact locations at campus detail.
    const cell = zoom < 16 ? 360 / (2 ** zoom * 8) : 0
    const location = cell ? `${Math.floor(point.longitude / cell)},${Math.floor(point.latitude / cell)}`
      : `${point.longitude.toFixed(6)},${point.latitude.toFixed(6)}`
    const same = locations.get(location) ?? []
    same.push(point)
    locations.set(location, same)
  }
  markers = [...locations.values()].map(same => {
    const first = same[0]!
    const mixed = same.some(p => p.type !== first.type)
    const nearby = same.some(p => p.latitude !== first.latitude || p.longitude !== first.longitude)
    const button = document.createElement('button')
    button.type = 'button'
    button.textContent = same.length > 1 ? String(same.length) : first.type === 'lost' ? '失' : '拾'
    button.title = same.length > 1 ? same.length + ' 条信息' : first.title
    button.setAttribute('aria-label', same.length > 1 ? `该${nearby ? '区域' : '位置'}有 ${same.length} 条失物招领信息` : first.title)
    Object.assign(button.style, { color: 'white', background: mixed ? '#7652b3' : first.type === 'lost' ? '#c63842' : '#2078b7', border: '3px solid white', borderRadius: '50%', width: '40px', height: '40px', fontWeight: 'bold', cursor: 'pointer', boxShadow: '0 3px 10px #0004' })
    button.addEventListener('click', e => {
      e.stopPropagation()
      if (nearby && map && map.getZoom() < 16) { map.setZoomAndCenter(16, [first.longitude, first.latitude]); return }
      openPoint(first, same)
    })
    return new sdk.Marker({ position: [first.longitude, first.latitude], content: button, anchor: 'center', bubble: false })
  })
  if (markers.length) map.add(markers)
}
watch(filtered, refresh)

function scheduleLoad() {
  window.clearTimeout(loadTimer)
  ++viewRevision
  request?.abort()
  loading.value = true
  loadTimer = window.setTimeout(() => void load(false), 250)
}
watch([keyword, category, filter], () => { closeDetails(); scheduleLoad() })

async function load(force = true) {
  if (disposed) return
  window.clearTimeout(loadTimer)
  const bounds = ready.value && map ? map.getBounds() : undefined
  const sw = bounds?.getSouthWest()
  const ne = bounds?.getNorthEast()
  const viewport = sw && ne ? { south: Math.max(-90, sw.getLat()), north: Math.min(90, ne.getLat()),
    west: Math.max(-180, sw.getLng()), east: Math.min(180, ne.getLng()) } : fallbackBounds
  const query = new URLSearchParams(Object.entries(viewport).map(([name, value]) => [name, value.toFixed(5)]))
  query.set('q', (keyword.value ?? '').trim())
  query.set('type', filter.value)
  if (category.value !== null) query.set('categoryId', String(category.value))
  const path = '/map/points?' + query
  if (!force && path === lastQuery && !failure.value) { loading.value = false; refresh(); return }
  request?.abort()
  const controller = new AbortController()
  request = controller
  const revision = ++viewRevision
  loading.value = true
  failure.value = ''
  try {
    const result = await api<{ points: Point[]; truncated: boolean }>(path, 'GET', undefined, undefined, undefined, { signal: controller.signal })
    if (disposed || revision !== viewRevision) return
    points.value = result.points.map(point => ({ ...point, lostPeriod: point.type === 'lost'
      ? lostDate(point.lostFromDate ?? null, point.lostToDate ?? null) : undefined }))
    presentedFilter.value = filter.value
    hasSnapshot.value = true
    truncated.value = result.truncated
    lastQuery = path
  } catch (e) {
    if (!disposed && revision === viewRevision && !controller.signal.aborted) failure.value = errorMessage(e) + (points.value.length ? '，当前仍显示上次标记。' : '')
  } finally {
    if (!disposed && revision === viewRevision) loading.value = false
  }
}
function fitMarkers() {
  if (!ready.value || !map) return
  if (markers.length === 1 && filtered.value[0]) map.setZoomAndCenter(18, [filtered.value[0].longitude, filtered.value[0].latitude])
  else if (markers.length > 1) map.setFitView(markers, false, [65, 55, 65, 55], 18)
  else backToCampus()
}
function backToCampus() { if (ready.value) map?.setZoomAndCenter(16, campusCenter) }
function zoom(delta: number) { if (ready.value && map) map.setZoom(Math.max(3, Math.min(20, map.getZoom() + delta))) }
async function locateMe() {
  if (!ready.value || !map || locating.value) return
  locating.value = true
  locationMessage.value = ''
  locationError.value = false
  try {
    const point = await locateCurrentPosition(sdk)
    if (disposed || !map) return
    currentLocation.value = point
    sort.value = 'near'
    const position: [number, number] = [point.longitude, point.latitude]
    if (!locationMarker) {
      const dot = document.createElement('div')
      dot.setAttribute('aria-label', '当前位置')
      Object.assign(dot.style, { width: '19px', height: '19px', border: '3px solid white', background: '#3478f6', borderRadius: '50%', boxShadow: '0 0 0 6px #3478f64d, 0 2px 10px #0004' })
      locationMarker = new sdk.Marker({ position, content: dot, anchor: 'center', zIndex: 150, bubble: false })
      map.add(locationMarker)
    } else locationMarker.setPosition(position)
    map.setZoomAndCenter(17, position)
    locationMessage.value = '已定位附近物品，距离为直线估算。'
  } catch (err) {
    if (!disposed) { locationError.value = true; locationMessage.value = err instanceof Error ? err.message : '定位失败' }
  } finally { if (!disposed) locating.value = false }
}

onMounted(async () => {
  void load(false)
  void itemApi.categories().then(value => { categories.value = value }).catch(() => {})
  if (!key) { mapFailure.value = true; return }
  timer = window.setTimeout(() => { if (!ready.value) { mapFailure.value = true } }, 12000)
  try {
    Object.assign(window, { _AMapSecurityConfig: { serviceHost: window.location.origin + '/_AMapService' } })
    sdk = await AMapLoader.load({ key, version: '2.0' })
    if (disposed || !container.value) return
    map = new sdk.Map(container.value, { center: campusCenter, zoom: 16, viewMode: '2D' })
    map.on('complete', () => { window.clearTimeout(timer); ready.value = true; mapFailure.value = false; void load(false) })
    map.on('moveend', scheduleLoad)
    map.on('zoomend', scheduleLoad)
  } catch { if (!disposed) mapFailure.value = true }
})
onBeforeUnmount(() => { disposed = true; ++detailRequest; ++viewRevision; request?.abort(); window.clearTimeout(timer); window.clearTimeout(loadTimer); map?.destroy() })
</script>

<template>
  <section class="campus-map-page">
    <div class="map-heading">
      <div><h1>校园失物招领地图</h1><p class="muted">温州大学茶山校区 · 查看实际遗失和拾获地点</p></div>
      <q-btn unelevated round icon="refresh" class="glass-surface glass-surface--raised" aria-label="刷新地图数据" :loading="loading" @click="load()" />
    </div>
    <GlassSurface class="map-search">
      <q-input v-model="keyword" outlined dense clearable label="搜索物品、特征或区域" maxlength="100">
        <template #prepend><q-icon name="search" /></template>
      </q-input>
      <q-select v-model="category" outlined dense label="物品类别" :options="[{ id: null, label: '全部类别' }, ...categories]" option-value="id" option-label="label" emit-value map-options />
    </GlassSurface>
    <div class="map-filters elastic-segments" role="group" aria-label="物品类型筛选">
      <q-btn v-for="option in filterOptions" :key="option.value" unelevated :ripple="false" :label="option.label" :aria-label="option.label" :aria-pressed="filter === option.value" @click="filter = option.value">
        <q-badge class="filter-count" :class="{ 'filter-count-hidden': presentedFilter !== 'all' && presentedFilter !== option.value }" color="transparent">{{ counts[option.value] }}</q-badge>
      </q-btn>
    </div>
    <div class="map-wrap refreshable-results" :aria-busy="loading">
      <div ref="container" class="campus-map-canvas" aria-label="失物招领标记地图" />
      <div class="map-controls" aria-label="地图操作">
        <q-btn round unelevated class="glass-surface glass-surface--raised" text-color="primary" icon="my_location" aria-label="定位当前位置" title="定位当前位置" :disable="!ready" :loading="locating" @click="locateMe" />
        <q-btn round unelevated class="glass-surface glass-surface--raised" text-color="primary" icon="filter_center_focus" aria-label="查看当前标点" title="查看当前标点" :disable="!ready" @click="fitMarkers" />
        <q-btn round unelevated class="glass-surface glass-surface--raised" text-color="primary" icon="school" aria-label="回到校园" title="回到校园" :disable="!ready" @click="backToCampus" />
        <GlassSurface raised class="zoom-controls">
          <q-btn flat color="primary" icon="add" aria-label="放大地图" :disable="!ready" @click="zoom(1)" />
          <q-separator />
          <q-btn flat color="primary" icon="remove" aria-label="缩小地图" :disable="!ready" @click="zoom(-1)" />
        </GlassSurface>
      </div>
      <GlassSurface raised class="map-legend"><span><i class="legend-dot lost" />遗失</span><span><i class="legend-dot found" />拾获</span><span><i class="legend-dot mixed" />多个物品</span></GlassSurface>
    </div>
    <p v-if="locationMessage" :role="locationError ? 'alert' : 'status'" :class="locationError ? 'error-banner' : 'muted'">{{ locationMessage }}</p>
    <p v-if="mapFailure" role="alert" class="error-banner">地图暂不可用，仍可浏览下方校园范围内已标记的公开信息。</p>
    <p v-if="truncated" role="status" class="muted">当前范围最多显示 200 条最新信息，请放大地图或缩小搜索条件查看更多。</p>
    <div v-if="failure" role="alert">{{ failure }} <q-btn flat label="重试" @click="load()" /></div>
    <div class="map-results-heading">
      <div><h2>{{ currentLocation ? '附近物品' : '地图物品' }}</h2><p class="muted">当前范围 {{ filtered.length }} 条公开信息</p></div>
      <q-btn-toggle v-if="currentLocation" v-model="sort" no-caps unelevated :ripple="false" toggle-color="primary" color="white" text-color="primary"
        :options="[{ label: '最近', value: 'near' }, { label: '最新', value: 'new' }]" />
    </div>
    <p v-if="hasSnapshot && !failure && !filtered.length" class="muted">暂无符合筛选条件的公开信息。</p>
    <q-list v-if="filtered.length" bordered separator class="map-results glass-surface">
      <q-item v-for="p in sorted" :key="pointKey(p)" clickable @click="openPoint(p)">
        <q-item-section avatar>
          <div v-if="p.image" class="result-thumb"><ItemPhoto :src="p.image" :alt="p.title" /></div>
          <span v-else class="result-icon" :class="p.type"><q-icon :name="p.type === 'lost' ? 'search' : 'inventory_2'" size="23px" /></span>
        </q-item-section>
        <q-item-section>
          <div class="result-title"><strong>{{ p.title }}</strong><span class="type-label" :class="p.type">{{ p.type === 'lost' ? '遗失' : '拾获' }}</span></div>
          <q-item-label caption>{{ [p.area, categoryName(p.categoryId), approximateDistance(p)].filter(Boolean).join(' · ') }}</q-item-label>
        </q-item-section>
        <q-item-section side><q-btn flat round icon="chevron_right" :to="p.href" :aria-label="'查看' + p.title" @click.stop /></q-item-section>
      </q-item>
    </q-list>

    <q-dialog v-model="detailOpen" position="bottom" @hide="closeDetails">
      <q-card v-if="selected" class="map-detail-sheet glass-surface glass-surface--raised">
        <div class="sheet-handle" aria-hidden="true" />
        <div class="sheet-heading">
          <div><span class="type-label" :class="selected.type">{{ selected.type === 'lost' ? '遗失物品' : '拾获物品' }}</span><h2>{{ selected.title }}</h2></div>
          <q-btn flat round icon="close" aria-label="关闭标点详情" @click="closeDetails" />
        </div>
        <div v-if="group.length > 1" class="same-location" aria-label="同一位置的物品">
          <span class="muted">该位置有 {{ group.length }} 条信息</span>
          <q-chip v-for="p in group" :key="pointKey(p)" clickable :color="pointKey(selected) === pointKey(p) ? 'primary' : 'grey-2'"
            :text-color="pointKey(selected) === pointKey(p) ? 'white' : 'dark'" @click="selectPoint(p)">{{ p.title }}</q-chip>
        </div>
        <div class="sheet-overview">
          <div class="detail-thumb" v-if="selected.image || foundDetail?.coverUrl"><ItemPhoto :src="foundDetail?.coverUrl || selected.image!" :alt="selected.title" eager /></div>
          <div class="sheet-main"><p>{{ foundDetail?.description || selected.text }}</p>
            <div class="detail-tags"><q-chip v-for="tag in foundDetail?.publicTags || selected.tags || []" :key="tag" dense color="grey-2" text-color="dark">{{ tag }}</q-chip></div>
          </div>
        </div>
        <dl class="detail-meta">
          <div><dt><q-icon name="place" /> 标记区域</dt><dd>{{ selected.area || '未标注区域' }}</dd></div>
          <div><dt><q-icon name="category" /> 物品类别</dt><dd>{{ foundDetail?.category?.label || categoryName(selected.categoryId) }}</dd></div>
          <div v-if="currentLocation"><dt><q-icon name="near_me" /> 直线距离</dt><dd>{{ approximateDistance(selected) }}</dd></div>
          <div v-if="selected.lostPeriod"><dt><q-icon name="event" /> 遗失时间</dt><dd>{{ selected.lostPeriod }}</dd></div>
          <div v-if="foundDetail?.foundStartAt"><dt><q-icon name="event" /> 拾获时间</dt><dd>{{ formatTime(foundDetail.foundStartAt) }}<template v-if="foundDetail.foundEndAt && foundDetail.foundEndAt !== foundDetail.foundStartAt"> 至 {{ formatTime(foundDetail.foundEndAt) }}</template></dd></div>
          <div v-if="foundDetail?.pickupPlace"><dt><q-icon name="inventory_2" /> 领取地点</dt><dd>{{ foundDetail.pickupPlace }}</dd></div>
          <div v-if="selected.publisher"><dt><q-icon name="person" /> 发布人</dt><dd>{{ selected.publisher }}</dd></div>
          <div><dt><q-icon name="schedule" /> 发布时间</dt><dd>{{ formatTime(selected.publishedAt) }}</dd></div>
        </dl>
        <p v-if="detailLoading" class="muted" role="status">正在加载更多信息…</p>
        <p v-else-if="detailFailure" class="muted" role="status">{{ detailFailure }}</p>
        <div class="sheet-actions">
          <q-btn unelevated color="primary" icon-right="arrow_forward" label="查看详情" :to="selected.href" />
          <q-btn outline color="primary" label="返回地图" @click="closeDetails" />
        </div>
      </q-card>
    </q-dialog>
  </section>
</template>
<style scoped>
.campus-map-page { display: grid; gap: 12px; }
.campus-map-page h1,.campus-map-page h2,.campus-map-page p { margin: 0; }
.map-heading,.map-results-heading { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.map-heading h1 { font-size: clamp(25px, 5vw, 34px); font-weight: 700; }
.map-heading p { font-size: .83rem; margin-top: 3px; }
.map-search { display: grid; grid-template-columns: minmax(0, 2fr) minmax(0, 1fr); gap: 8px; padding: 10px; --glass-radius: 24px; }
.map-filters .q-btn { min-height: 44px; border: 1px solid rgb(29 29 31 / 12%); border-radius: 22px; background: rgb(255 255 255 / 60%); color: var(--glass-ink); }
.map-filters .q-btn[aria-pressed='true'] { background: transparent; color: var(--glass-accent); }
.filter-count { margin-left: 3px; color: inherit; font-weight: 600; }
.filter-count-hidden { visibility: hidden; }
.map-wrap { position: relative; isolation: isolate; }
.campus-map-canvas { position: relative; isolation: isolate; height: min(55vh, 570px); min-height: 320px; background: #eef2ed; border-radius: 26px; overflow: hidden; border: 1px solid rgb(255 255 255 / 82%); }
.map-controls { position: absolute; right: 10px; top: 12px; display: grid; gap: 9px; z-index: 2; }
.map-controls > .q-btn { --glass-radius: 22px; }
.map-controls > .q-btn { min-width: 44px; min-height: 44px; }
.zoom-controls { display: grid; --glass-radius: 22px; overflow: hidden; }
.zoom-controls .q-btn { min-height: 40px; }
.map-legend { display: flex; align-items: center; gap: 12px; flex-wrap: wrap; position: absolute; left: 10px; bottom: 25px; z-index: 2; --glass-radius: 18px; padding: 7px 10px; font-size: .75rem; }
.map-legend span { display: flex; align-items: center; gap: 4px; }
.legend-dot { width: 9px; height: 9px; border-radius: 50%; background: #7652b3; }
.legend-dot.lost { background: #c63842; }.legend-dot.found { background: #2078b7; }
.map-results-heading h2 { font-size: 1.15rem; }
.map-results-heading p { font-size: .8rem; }
.map-results { border-radius: 26px; overflow: hidden; background: transparent; }
.result-thumb,.result-icon { width: 46px; height: 46px; border-radius: 10px; overflow: hidden; display: grid; place-items: center; }
.result-thumb :deep(img),.detail-thumb :deep(img) { width: 100%; height: 100%; object-fit: cover; }
.result-icon.lost,.type-label.lost { background: #fce7e8; color: #a92c35; }
.result-icon.found,.type-label.found { background: #e2effb; color: #175f9a; }
.result-title { display: flex; gap: 6px; align-items: center; flex-wrap: wrap; }
.type-label { display: inline-block; border-radius: 5px; padding: 2px 7px; font-size: .75rem; font-weight: 600; }
.map-detail-sheet { width: min(100%, 620px); max-height: 84vh; overflow: auto; --glass-radius: 26px 26px 0 0; padding: 6px 20px calc(18px + env(safe-area-inset-bottom)); }
.sheet-handle { width: 38px; height: 4px; border-radius: 4px; background: #c5cbd3; margin: 6px auto 12px; }
.sheet-heading { display: flex; justify-content: space-between; align-items: start; gap: 10px; }
.sheet-heading h2 { font-size: 1.3rem; line-height: 1.4; margin: 6px 0 12px; overflow-wrap: anywhere; }
.same-location { padding: 8px 0; display: flex; flex-wrap: wrap; gap: 4px; align-items: center; }
.same-location > span { width: 100%; font-size: .82rem; }
.sheet-overview { display: flex; gap: 12px; align-items: flex-start; padding-bottom: 12px; border-bottom: 1px solid #dce1e8; }
.sheet-main { flex: 1; min-width: 0; }.sheet-main p { margin: 0; overflow-wrap: anywhere; }
.detail-thumb { flex: 0 0 92px; width: 92px; height: 92px; border-radius: 10px; overflow: hidden; }
.detail-tags { display: flex; flex-wrap: wrap; margin-left: -5px; }
.detail-meta { margin: 7px 0 12px; display: grid; gap: 0; }
.detail-meta div { display: grid; grid-template-columns: 104px minmax(0,1fr); gap: 10px; padding: 8px 0; border-bottom: 1px solid #dce1e86b; font-size: .875rem; }
.detail-meta dt { color: #657182; }.detail-meta dd { margin: 0; overflow-wrap: anywhere; }
.sheet-actions { display: flex; gap: 8px; margin-top: 10px; }.sheet-actions .q-btn { min-height: 44px; flex: 1; border-radius: 22px; }
@media(max-width: 450px) { .map-search { grid-template-columns: minmax(0,1fr); } }
</style>
