<script setup lang="ts">
import PageBack from '../components/PageBack.vue'
import { computed, defineAsyncComponent, nextTick, onMounted, ref, watch } from 'vue'
import { onBeforeRouteLeave } from 'vue-router'
import { QCard } from 'quasar'
import ListLoading from '../components/ListLoading.vue'
import ItemStatus from '../components/ItemStatus.vue'
import ItemPhoto from '../components/ItemPhoto.vue'
import GlassSurface from '../components/GlassSurface.vue'
import IosPageHeading from '../components/IosPageHeading.vue'
import IosEmptyState from '../components/IosEmptyState.vue'
import IosGroup from '../components/IosGroup.vue'
import CampusAreaFilter from '../features/item-browse/CampusAreaFilter.vue'
import ItemCardMetadata from '../features/item-browse/ItemCardMetadata.vue'
import ItemPreviewDialog from '../features/item-browse/ItemPreviewDialog.vue'
import { useBrowsePresentation } from '../features/item-browse/browsePresentation'
import { itemApi, type Area, type ItemCard } from '../services/items'
import { useItemFeed } from '../stores/itemFeed'

const props = defineProps<{ mapMode?: boolean }>()
const feed = useItemFeed()
const { browse, shown } = useBrowsePresentation(feed)
const ItemTagWall = defineAsyncComponent(() => import('../features/item-browse/ItemTagWall.vue'))
const AmapCampusMap = defineAsyncComponent(() => import('../features/item-browse/AmapCampusMap.vue'))
const amapKey = import.meta.env.VITE_AMAP_KEY?.trim()
const amapFailed = ref(false)
const wallView = computed(() => !props.mapMode && browse.view === 'wall')
const displayedView = ref(browse.view)
const displayedWall = computed(() => !props.mapMode && displayedView.value === 'wall')
const matchingItems = computed(() => props.mapMode ? feed.items : shown.value)
const viewOptions = [
  { value: 'wall' as const, label: '挂签墙' },
  { value: 'list' as const, label: '列表' },
]
const dateLabel = new Intl.DateTimeFormat('zh-CN', { month: 'long', day: 'numeric', weekday: 'long', timeZone: 'Asia/Shanghai' })
  .formatToParts(new Date()).map(part => part.type === 'weekday' ? ' ' + part.value : part.value).join('')
const statusFilters = [
  { key: 'all', label: '全部' },
  { key: 'open', label: '待认领' },
  { key: 'claimed', label: '已认领' },
] as const
const keyword = ref(feed.filters.q)
const selectedArea = ref(feed.filters.areaId)
const catalog = ref<Area[]>([])
const areaError = ref(false)
const focusedArea = ref<number | null>(selectedArea.value)
const pageKey = props.mapMode ? 'map' : 'items'
const pageSize = computed(() => props.mapMode ? 50 : wallView.value ? 6 : 10)
const currentPage = computed(() => feed.currentPage)
const displayedItems = matchingItems
const featuredItem = computed(() => displayedItems.value[0])
const recentItems = computed(() => displayedItems.value.slice(1))
const hasNextPage = computed(() => !!feed.nextCursor)
const lastPage = computed(() => feed.lastPage)
const resultsHeading = ref<HTMLElement>()
const mapPanel = ref<HTMLElement>()
const previewItem = ref<ItemCard>()
const previewOpen = ref(false)

const groups = computed(() => {
  const areas = new Map(catalog.value.map(area => [area.id, area]))
  const grouped = new Map<number, typeof feed.items>()
  for (const item of feed.items) {
    if (!item.area) continue
    areas.set(item.area.id, item.area)
    const existing = grouped.get(item.area.id)
    if (existing) existing.push(item)
    else grouped.set(item.area.id, [item])
  }
  return [...areas.values()].map(area => ({ area, items: grouped.get(area.id) ?? [] }))
})
const focused = computed(() => groups.value.find(group => group.area.id === focusedArea.value))
const filterAreas = computed(() => groups.value.map(group => group.area))
const mapGroups = computed(() => selectedArea.value === null ? groups.value
  : groups.value.filter(group => group.area.id === selectedArea.value))
const bounds = computed(() => {
  const latitudes = mapGroups.value.map(({ area }) => area.latitude)
  const longitudes = mapGroups.value.map(({ area }) => area.longitude)
  return {
    south: Math.min(...latitudes), north: Math.max(...latitudes),
    west: Math.min(...longitudes), east: Math.max(...longitudes),
  }
})

function mapPosition(area: Area) {
  const { south, north, west, east } = bounds.value
  const x = east === west ? 50 : 18 + 64 * (area.longitude - west) / (east - west)
  const y = north === south ? 50 : 18 + 64 * (north - area.latitude) / (north - south)
  return { left: x + '%', top: y + '%' }
}

async function loadAreas() {
  areaError.value = false
  try {
    catalog.value = await itemApi.areas()
  } catch {
    areaError.value = true
  }
}

onMounted(() => {
  void loadAreas()
  void feed.resume(pageSize.value)
})

watch(() => [browse.view, browse.status], () => search())
watch(() => feed.loaded, loaded => {
  if (loaded) displayedView.value = browse.view
})

async function turnPage(page: number) {
  await feed.loadPage(page, pageSize.value)
  if (!feed.loaded || feed.loading || feed.error || feed.currentPage !== page) return
  await nextTick()
  resultsHeading.value?.focus({ preventScroll: true })
  if (resultsHeading.value && resultsHeading.value.getBoundingClientRect().top < 0) {
    resultsHeading.value.scrollIntoView({ block: 'start', behavior: window.matchMedia('(prefers-reduced-motion: reduce)').matches ? 'instant' : 'smooth' })
  }
}

onBeforeRouteLeave(() => { feed.scroll[pageKey] = window.scrollY })
watch(() => feed.items.find(item => item.id === feed.selectedId)?.area?.id,
  (id) => { if (id !== undefined) focusedArea.value = id }, { immediate: true })

function search() {
  focusedArea.value = selectedArea.value
  const status = props.mapMode || browse.status === 'all' ? undefined : browse.status === 'open' ? 'OPEN' : 'CLAIMED'
  void feed.search({ q: keyword.value, areaId: selectedArea.value, status }, pageSize.value)
}

watch(keyword, (_, __, onCleanup) => {
  const timer = window.setTimeout(() => {
    if (keyword.value.trim() !== feed.filters.q) search()
  }, 250)
  onCleanup(() => window.clearTimeout(timer))
})

function filterArea(id: number | null) {
  if (id !== null && !catalog.value.some(area => area.id === id)) {
    const area = groups.value.find(group => group.area.id === id)?.area
    if (area) catalog.value.push(area)
  }
  selectedArea.value = id
  search()
}

function chooseArea(id: number) {
  focusedArea.value = id
  const items = groups.value.find(group => group.area.id === id)?.items ?? []
  feed.selectedId = items[0]?.id ?? null
  if (items.length === 1 && items[0]) {
    void focusCard(items[0].id)
  }
}

async function focusCard(id: string) {
  feed.selectedId = id
  await nextTick()
  document.getElementById('item-' + id)?.scrollIntoView({ block: 'nearest', behavior: 'smooth' })
}

function showOnMap(id: string) {
  feed.selectedId = id
  mapPanel.value?.scrollIntoView({ block: 'start', behavior: 'smooth' })
}

function openPreview(item: ItemCard) {
  previewItem.value = item
  previewOpen.value = true
}

function statusLabel(status: ItemCard['status']) {
  return { OPEN: '待认领', HANDOVER: '待交接', CLAIMED: '已认领' }[status]
}
</script>

<template>
  <section class="home items-feed" :class="{ 'glass-feed': !mapMode }">
    <IosPageHeading v-if="mapMode" title="校园地图" description="点标点查看拾获物，放大地图可区分相邻楼栋。" />
    <header v-else class="glass-feed-heading">
      <div><p class="feed-date">{{ dateLabel }}</p><h1>招领</h1></div>
      <q-btn unelevated no-caps class="glass-surface glass-surface--raised feed-publish" icon="add" label="我捡到了" to="/items/new" />
    </header>
    <component :is="mapMode ? QCard : GlassSurface" :flat="mapMode || undefined" class="items-search-card" :class="{ 'ios-card': mapMode }">
      <q-form class="feed-search" role="search" @submit.prevent="search">
        <q-input id="feed-search-input" v-model="keyword" outlined dense maxlength="100" type="search" aria-label="搜索拾获物"
          placeholder="物品名称、描述或领取地点">
          <template #prepend><q-icon name="search" /></template>
        </q-input>
        <q-btn type="submit" unelevated color="primary" label="搜索" />
      </q-form>
      <div class="feed-tools">
      <CampusAreaFilter v-if="mapMode" :model-value="selectedArea" :areas="filterAreas" @update:model-value="filterArea" />
      <PageBack v-if="mapMode" fallback="/items" label="返回列表" />
      <q-btn v-else flat color="primary" icon="map" label="校园地图" to="/map" />
      <q-btn flat color="primary" icon="edit_note" label="寻物登记" :to="{ name: 'report-new' }" />
      </div>
    </component>
    <q-banner v-if="areaError" dense class="error-banner" role="status">
      区域列表加载失败。
      <template #action><q-btn flat color="negative" label="重试" @click="loadAreas" /></template>
    </q-banner>

    <section v-if="mapMode" ref="mapPanel" class="card campus-map" aria-labelledby="campus-map-title">
      <h2 id="campus-map-title">温州大学茶山校区</h2>
      <AmapCampusMap v-if="amapKey && !amapFailed && mapGroups.length" :amap-key="amapKey"
        :groups="mapGroups" :focused-area="focusedArea" @choose="chooseArea" @unavailable="amapFailed = true" />
      <div v-else-if="mapGroups.length" class="map-plane" aria-label="校园区域示意图">
        <span class="map-north" aria-hidden="true">↑ 北</span>
        <q-btn v-for="group in mapGroups" :key="group.area.id" round unelevated class="map-marker"
          :class="{ 'map-marker-active': focusedArea === group.area.id }"
          :style="mapPosition(group.area)" :aria-pressed="focusedArea === group.area.id"
          :aria-label="group.area.label + '，' + group.items.length + ' 件拾获物'"
          icon="place" :label="group.items.length" @click="chooseArea(group.area.id)" />
      </div>
      <div v-if="amapFailed" class="map-service-status" role="status">
        <span>高德底图暂时不可用，当前显示校园示意图。</span>
        <q-btn flat dense color="primary" label="重试底图" @click="amapFailed = false" />
      </div>
      <div v-if="focused" class="map-result">
        <div class="map-result-title">
          <h3>{{ focused.area.label }}</h3>
          <q-btn v-if="focused.area.id !== selectedArea" flat color="primary" label="仅看此区域" @click="filterArea(focused.area.id)" />
        </div>
        <div v-if="focused.items.length" class="map-items">
          <q-btn v-for="item in focused.items" :key="item.id" outline color="primary" no-caps
            icon-right="arrow_downward" :label="item.name" @click="focusCard(item.id)" />
        </div>
        <p v-else class="muted">已加载记录中没有该区域的拾获物。</p>
      </div>
      <p v-if="!mapGroups.length" class="muted">暂无可绘制的校园区域，仍可浏览下方列表。</p>
    </section>

    <div v-if="mapMode" class="section-title item-list-title">
      <h2 ref="resultsHeading" tabindex="-1" class="feed-results-heading">拾获物</h2>
    </div>
    <template v-else>
      <GlassSurface class="feed-view-glass elastic-segments" role="group" aria-label="招领视图">
        <q-btn v-for="option in viewOptions" :key="option.value" flat no-caps :ripple="false" :label="option.label"
          :aria-pressed="browse.view === option.value" @click="browse.view = option.value" />
      </GlassSurface>
      <div ref="resultsHeading" tabindex="-1" class="feed-results-heading feed-filter-bar">
        <div class="feed-filters elastic-segments" role="group" aria-label="认领状态">
          <q-btn v-for="filter in statusFilters" :key="filter.key" unelevated no-caps :ripple="false" :label="filter.label"
            :aria-pressed="browse.status === filter.key" @click="browse.status = filter.key" />
        </div>
        <div class="feed-area">
          <CampusAreaFilter :model-value="selectedArea" :areas="filterAreas" @update:model-value="filterArea" />
        </div>
      </div>
    </template>
    <div class="feed-results refreshable-results" :aria-busy="feed.loading && feed.hasSnapshot">
      <q-banner v-if="feed.error && feed.hasSnapshot" rounded class="error-banner" role="alert">
        更新失败。{{ feed.error }}<span v-if="displayedItems.length"> 当前仍显示上次结果。</span>
        <template #action><q-btn flat color="negative" label="重试" @click="feed.retry(pageSize)" /></template>
      </q-banner>
      <ItemTagWall v-if="displayedWall && displayedItems.length" :items="displayedItems" @select="feed.selectedId = $event" />
      <div v-else-if="!mapMode && featuredItem" class="glass-item-list">
        <article :id="'item-' + featuredItem.id" :key="featuredItem.id" class="item-row featured-item"
          :class="{ 'item-selected': feed.selectedId === featuredItem.id, 'item-row--claimed': featuredItem.status === 'CLAIMED' }">
          <div class="featured-photo"><ItemPhoto :src="featuredItem.coverUrl" :alt="featuredItem.name" fit="contain" eager /></div>
          <span class="featured-label">{{ currentPage === 1 ? '最新拾获' : '拾获物' }}</span>
          <GlassSurface raised class="featured-caption">
            <div class="list-item-copy">
              <h3>{{ featuredItem.name }}</h3>
              <p class="list-item-meta">{{ featuredItem.area?.label ?? '区域未标注' }} · <span class="list-item-status">{{ statusLabel(featuredItem.status) }}</span></p>
              <ItemCardMetadata :item="featuredItem" />
            </div>
            <q-btn unelevated no-caps class="list-item-action" :label="featuredItem.status === 'OPEN' ? '认领' : '查看'"
              :aria-label="'详情：' + featuredItem.name" aria-haspopup="dialog" @click="openPreview(featuredItem)" />
          </GlassSurface>
        </article>
        <section v-if="recentItems.length" class="recent-items" aria-label="最近拾获">
          <h2>最近拾获</h2>
          <article v-for="item in recentItems" :id="'item-' + item.id" :key="item.id" class="item-row recent-item"
            :class="{ 'item-selected': feed.selectedId === item.id, 'item-row--claimed': item.status === 'CLAIMED' }">
            <div class="recent-photo"><ItemPhoto :src="item.coverUrl" :alt="item.name" /></div>
            <div class="list-item-copy">
              <h3>{{ item.name }}</h3>
              <p class="list-item-meta">{{ item.area?.label ?? '区域未标注' }} · <span class="list-item-status">{{ statusLabel(item.status) }}</span></p>
              <ItemCardMetadata :item="item" />
            </div>
            <q-btn unelevated no-caps class="list-item-action" :label="item.status === 'OPEN' ? '认领' : '查看'"
              :aria-label="'详情：' + item.name" aria-haspopup="dialog" @click="openPreview(item)" />
          </article>
        </section>
      </div>
      <IosGroup v-else-if="displayedItems.length" class="item-list">
        <article v-for="item in displayedItems" :id="'item-' + item.id" :key="item.id" class="item-row"
          :class="{ 'item-selected': feed.selectedId === item.id }">
          <div class="item-row-heading">
            <h3>{{ item.name }}</h3>
            <ItemStatus :status="item.status" />
          </div>
          <button v-if="mapMode && item.area" type="button" class="item-row-place item-row-map-link"
            :aria-label="'在地图上查看' + item.area.label" @click="showOnMap(item.id)">
            <q-icon name="place" class="ios-small-icon" aria-hidden="true" /><span>{{ item.area.label }}</span>
          </button>
          <div v-else class="item-row-place">
            <q-icon name="place" class="ios-small-icon" aria-hidden="true" /><span>{{ item.area?.label ?? '区域未标注' }}</span>
          </div>
          <q-btn flat no-caps color="primary" label="详情" icon-right="chevron_right" class="item-row-details"
            :aria-label="'详情：' + item.name" aria-haspopup="dialog" @click="openPreview(item)" />
        </article>
      </IosGroup>
      <IosEmptyState v-else-if="feed.hasSnapshot && !feed.error" title="暂无拾获物"
        :description="feed.filters.q || feed.filters.areaId || (!mapMode && browse.status !== 'all') ? '当前没有符合条件的拾获物。' : '暂时没有拾获物。'">
        <q-btn outline color="primary" label="登记寻物" :to="{ name: 'report-new' }" />
      </IosEmptyState>
      <ListLoading v-if="!feed.hasSnapshot && !feed.error" label="正在加载拾获物" />
      <IosEmptyState v-else-if="feed.error && !feed.hasSnapshot" error icon="error" title="加载失败" :description="feed.error">
        <q-btn outline color="primary" label="重试" @click="feed.retry(pageSize)" />
      </IosEmptyState>
      <nav v-if="displayedItems.length && (currentPage > 1 || hasNextPage || feed.nextCursor)" class="feed-pagination" aria-label="拾获物分页">
        <q-btn outline no-caps color="primary" icon="chevron_left" label="上一页"
          :disable="currentPage === 1 || feed.loading || !feed.loaded" @click="turnPage(currentPage - 1)" />
        <span class="feed-page-number" aria-live="polite">第 {{ currentPage }} 页<span v-if="lastPage"> / 共 {{ lastPage }} 页</span></span>
        <q-btn outline no-caps color="primary" icon-right="chevron_right" label="下一页"
          :disable="!hasNextPage || feed.loading || !feed.loaded" @click="turnPage(currentPage + 1)" />
      </nav>
    </div>
    <q-btn v-if="mapMode" unelevated color="primary" class="publish-fab" icon="add" label="我捡到了" to="/items/new" />
    <ItemPreviewDialog v-model="previewOpen" :item="previewItem" @open-full="feed.selectedId = $event" />
  </section>
</template>

<style scoped>
.items-feed { display: grid; align-content: start; gap: var(--ios-space-3); container-type: inline-size; }
.feed-results { display: grid; gap: inherit; min-width: 0; }
.items-feed .ios-page-heading { margin: 0; }
.items-search-card { display: grid; gap: var(--ios-space-2); }
.items-search-card .feed-tools { margin: 0; display: grid; grid-template-columns: minmax(0, 1fr) auto auto; }
.items-search-card .feed-tools :deep(.q-btn) { padding-inline: var(--ios-space-2); }
.item-list-title { margin: 0; flex-wrap: wrap; gap: var(--ios-space-2); align-items: center; }
.feed-filters { margin: 0; gap: var(--ios-space-2); }
.feed-filters .q-chip { border-radius: var(--ios-button-radius); padding-inline: var(--ios-space-3); min-height: var(--ios-touch); font-size: var(--ios-subhead); font-weight: 500; }
.feed-results-heading { scroll-margin-top: calc(var(--header-height) + var(--ios-space-3)); }
.feed-pagination { display: grid; grid-template-columns: 1fr auto 1fr; align-items: center; gap: var(--ios-space-2); margin-block: var(--ios-space-2); }
.feed-pagination > :first-child { justify-self: start; }
.feed-pagination > :last-child { justify-self: end; }
.feed-pagination .q-btn { padding-inline: var(--ios-space-2); }
.feed-pagination .q-btn :deep(.on-left) { margin-right: var(--ios-space-1); }
.feed-pagination .q-btn :deep(.on-right) { margin-left: var(--ios-space-1); }
.feed-page-number { color: var(--muted); font-size: var(--ios-caption); white-space: nowrap; font-variant-numeric: tabular-nums; }
.item-row {
  display: grid;
  grid-template-columns: minmax(0, 1.5fr) minmax(0, 1fr) auto;
  align-items: center;
  gap: var(--ios-space-1) var(--ios-space-3);
  min-height: var(--ios-space-6);
  padding: var(--ios-space-2) var(--ios-space-3);
  scroll-margin-block: calc(var(--header-height) + var(--ios-space-2));
}
.item-row + .item-row { border-top: 1px solid var(--border); }
.items-feed:not(.glass-feed) .item-row.item-selected { background: var(--accent); color: var(--on-accent); }
.item-row-heading { display: flex; flex-wrap: wrap; align-items: center; gap: var(--ios-space-1) var(--ios-space-2); min-width: 0; }
.item-row-heading h3 { margin: 0; font-size: var(--ios-body); font-weight: 600; line-height: 1.4; overflow-wrap: anywhere; }
.item-row-heading :deep(.q-chip) { margin: 0; }
.item-row-place { display: inline-flex; align-items: center; gap: var(--ios-space-1); min-width: 0; color: var(--muted); font-size: var(--ios-caption); }
.item-row-place span { min-width: 0; overflow-wrap: anywhere; }
.item-row-map-link { border: 0; background: transparent; padding: 0; text-align: left; cursor: pointer; color: var(--primary); }
.item-row-map-link:hover span { text-decoration: underline; }
.item-row-details { grid-column: 3; justify-self: end; min-height: var(--ios-touch); padding-inline: var(--ios-space-2); white-space: nowrap; }
.item-row-details :deep(.on-right) { margin-left: var(--ios-space-1); font-size: var(--ios-icon-small); }
.publish-fab { border-radius: var(--ios-button-radius); }
@container (max-width: 560px) {
  .items-search-card .feed-tools { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .items-search-card .feed-tools :deep(.campus-area-filter) { grid-column: 1 / -1; }
  .item-row { grid-template-columns: minmax(0, 1fr) auto; gap: var(--ios-space-1) var(--ios-space-2); }
  .item-row-details { grid-column: 2; grid-row: 1 / 3; }
}

/* The home design is isolated from the shared map presentation. */
.glass-feed { --primary: var(--glass-accent); --muted: var(--glass-muted); gap: 14px; padding-bottom: 16px; color: var(--glass-ink); }
.glass-feed-heading { display: flex; justify-content: space-between; align-items: flex-end; gap: 12px; }
.glass-feed-heading h1 { font-size: 34px; line-height: 42px; font-weight: 700; letter-spacing: 0; }
.feed-date { font-size: 13px; font-weight: 600; color: var(--glass-muted); }
.feed-publish { --glass-radius: 22px; min-height: 44px; padding-inline: 14px; font-size: 14px; }
.feed-publish :deep(.on-left) { margin-right: 6px; }
.glass-feed .items-search-card { --glass-radius: 24px; padding: 8px; gap: 4px; }
.glass-feed .feed-search :deep(.q-field__control) { border-radius: 22px; background: rgb(255 255 255 / 68%); }
.glass-feed .feed-search :deep(.q-field__control::before) { border-color: transparent; }
.glass-feed .feed-search :deep(.q-field__native) { font-size: 14px; }
.glass-feed .feed-search .q-btn { border-radius: 22px; background: #1d1d1f !important; font-size: 14px; }
.glass-feed .items-search-card .feed-tools { grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 4px; }
.glass-feed .feed-tools .q-btn { color: var(--glass-accent) !important; font-size: 14px; }
.feed-view-glass { --glass-radius: 24px; padding: 4px; }
.feed-view-glass .q-btn { min-height: 40px; border-radius: 20px; font-size: 14px; font-weight: 700; color: var(--glass-ink); }
.feed-view-glass .q-btn[aria-pressed='true'] { color: var(--glass-accent); }
.feed-filter-bar { display: flex; align-items: center; justify-content: space-between; flex-wrap: wrap; gap: 8px; }
.glass-feed .feed-filters .q-btn { min-height: 44px; padding-inline: 16px; border-radius: 22px; font-size: 14px; font-weight: 600; color: var(--glass-ink); background: rgb(255 255 255 / 60%); white-space: nowrap; }
.glass-feed .feed-filters .q-btn[aria-pressed='true'] { background: transparent; color: var(--glass-accent); }
.feed-area { flex: 0 1 auto; min-width: 0; max-width: 100%; margin-inline-start: auto; }
.feed-area :deep(.area-trigger) { color: var(--glass-accent) !important; padding-inline: 0; font-size: 14px; min-height: 44px; }
.feed-area :deep(.area-trigger.q-btn--outline::before) { border: 0; }
.feed-area :deep(.area-trigger .q-icon.on-left) { display: none; }
.feed-area :deep(.area-trigger .q-icon.on-right) { margin-left: 2px; font-size: 16px; }
.feed-area :deep(.area-trigger .block) { white-space: normal; }
.glass-item-list { display: grid; gap: 14px; }
.glass-item-list .item-row { padding: 0; border: 0; min-width: 0; }
.glass-item-list .item-selected { outline: 2px solid var(--glass-accent); outline-offset: 2px; }
.featured-item { display: grid; grid-template-columns: minmax(0, 1fr); gap: 0; position: relative; overflow: hidden; border-radius: 26px; background: linear-gradient(160deg, #7fa2ff, #b9a4f5 55%, #f4b8d0); box-shadow: 0 14px 32px rgb(70 80 160 / 25%); }
.featured-photo { height: 174px; margin: 10px 20px 0; display: grid; place-items: center; overflow: hidden; border-radius: 18px; }
.featured-photo :deep(.q-img) { width: 100%; height: 100%; }
.featured-photo :deep(.photo-placeholder) { background: transparent; }
.featured-label { position: absolute; top: 18px; left: 20px; background: rgb(255 255 255 / 82%); border-radius: 14px; padding: 4px 10px; font-size: 13px; font-weight: 700; }
.featured-caption { --glass-radius: 18px; margin: 0 10px 10px; display: flex; align-items: center; justify-content: space-between; gap: 8px; padding: 8px 16px; min-height: 68px; }
.list-item-copy { flex: 1; min-width: 0; }
.list-item-copy h3 { margin: 0; font-size: 16px; font-weight: 600; line-height: 1.4; overflow-wrap: anywhere; }
.list-item-meta { color: var(--glass-muted); font-size: 13px; margin: 3px 0 3px; overflow-wrap: anywhere; line-height: 1.35; }
.featured-caption .list-item-copy h3 { font-size: 17px; font-weight: 700; }
.featured-caption .list-item-meta { font-size: 12px; color: #33333a; }
.list-item-action { flex: none; min-width: 72px; min-height: 44px; border-radius: 22px; font-weight: 700; font-size: 15px; background: rgb(120 120 128 / 14%); color: var(--glass-accent); }
.featured-caption .list-item-action { background: #fff; }
.recent-items h2 { font-size: 22px; font-weight: 700; margin-bottom: 4px; }
.glass-item-list .recent-item { display: flex; align-items: center; gap: 14px; min-height: 76px; padding-block: 8px; }
.recent-photo { flex: 0 0 60px; width: 60px; height: 60px; border-radius: 15px; overflow: hidden; background: rgb(255 255 255 / 45%); }
.recent-photo :deep(.q-img) { width: 100%; height: 100%; }
.recent-photo :deep(.photo-placeholder) { background: transparent; }
.item-row--claimed :is(.featured-photo, .recent-photo) :deep(.q-img) { filter: saturate(.55); }
.item-row--claimed .list-item-status { color: var(--claimed-ink); font-weight: 600; }
.item-row--claimed .list-item-action { color: var(--claimed-ink); }
.glass-feed .feed-pagination .q-btn { color: var(--glass-accent) !important; background: rgb(255 255 255 / 55%); }
@container (min-width: 680px) {
  .glass-feed .items-search-card { grid-template-columns: minmax(0, 1fr) auto; align-items: center; }
  .glass-item-list { grid-template-columns: minmax(0, 1fr) minmax(0, 1fr); gap: 24px; align-items: start; }
  .featured-item { position: sticky; top: calc(var(--header-height) + 18px); }
  .featured-photo { height: 254px; }
}
@container (max-width: 355px) {
  .glass-feed .feed-filters { --segment-gap: 5px; }
  .glass-feed .feed-filters .q-btn { padding-inline: 12px; }
  .feed-area :deep(.area-trigger) { font-size: 13px; }
  .feed-area :deep(.area-trigger .q-icon.on-right) { display: none; }
}
</style>
