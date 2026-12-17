<script setup lang="ts">
import PageBack from '../components/PageBack.vue'
import { computed, defineAsyncComponent, nextTick, onMounted, ref, watch } from 'vue'
import { onBeforeRouteLeave } from 'vue-router'
import ListLoading from '../components/ListLoading.vue'
import ItemStatus from '../components/ItemStatus.vue'
import CampusAreaFilter from '../features/item-browse/CampusAreaFilter.vue'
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
const matchingItems = computed(() => props.mapMode ? feed.items : shown.value)
const viewOptions = [
  { value: 'wall', label: '挂签墙', icon: 'local_offer' },
  { value: 'list', label: '列表', icon: 'view_list' },
]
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
const pageLimit = props.mapMode ? 50 : undefined
const pageSize = computed(() => wallView.value ? 6 : 10)
const currentPage = computed(() => feed.pages[pageKey])
const pageStart = computed(() => (currentPage.value - 1) * pageSize.value)
const pageEnd = computed(() => currentPage.value * pageSize.value)
const displayedItems = computed(() => matchingItems.value.slice(pageStart.value, pageEnd.value))
const hasNextPage = computed(() => matchingItems.value.length > pageEnd.value)
const lastPage = computed(() => feed.nextCursor ? null : Math.max(1, Math.ceil(matchingItems.value.length / pageSize.value)))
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
  if (!feed.loaded) {
    void feed.load(false, pageLimit)
  } else if (pageLimit && feed.nextCursor && feed.items.length < pageLimit) {
    void feed.load(true, pageLimit - feed.items.length)
  } else {
    void feed.refreshSelection()
  }
})

watch(() => [browse.view, browse.status], () => { feed.pages.items = 1 })
watch([() => feed.loaded, () => feed.loading, () => feed.error, () => feed.nextCursor,
  () => matchingItems.value.length, pageEnd], () => {
  if (!feed.loaded || feed.loading || feed.error) return
  if (feed.nextCursor && matchingItems.value.length <= pageEnd.value) {
    void feed.load(true, pageLimit)
  } else if (lastPage.value !== null && currentPage.value > lastPage.value) {
    feed.pages[pageKey] = lastPage.value
  }
})

async function turnPage(page: number) {
  feed.pages[pageKey] = page
  await nextTick()
  resultsHeading.value?.focus({ preventScroll: true })
  resultsHeading.value?.scrollIntoView({ block: 'start' })
}

onBeforeRouteLeave(() => { feed.scroll[pageKey] = window.scrollY })
watch(() => feed.items.find(item => item.id === feed.selectedId)?.area?.id,
  (id) => { if (id !== undefined) focusedArea.value = id }, { immediate: true })

function search() {
  focusedArea.value = selectedArea.value
  void feed.search({ q: keyword.value, areaId: selectedArea.value }, pageLimit)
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
  const index = matchingItems.value.findIndex(item => item.id === id)
  if (index >= 0) feed.pages[pageKey] = Math.floor(index / pageSize.value) + 1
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
</script>

<template>
  <section class="home">
    <q-card flat class="feed-hero">
      <div>
        <h1>{{ mapMode ? '校园地图' : '失物招领' }}</h1>
        <p>{{ mapMode ? '点标点查看拾获物，放大地图可区分相邻楼栋。' : '来招领处找找你丢失的物品。' }}</p>
      </div>
      <q-form class="feed-search" role="search" @submit.prevent="search">
        <q-input v-model="keyword" outlined dense maxlength="100" type="search" aria-label="搜索拾获物"
          placeholder="物品名称、描述或领取地点">
          <template #prepend><q-icon name="search" color="primary" /></template>
        </q-input>
        <q-btn type="submit" unelevated color="primary" label="搜索" />
      </q-form>
    </q-card>

    <div class="feed-tools">
      <CampusAreaFilter :model-value="selectedArea" :areas="filterAreas" @update:model-value="filterArea" />
      <PageBack v-if="mapMode" fallback="/items" label="返回列表" />
      <q-btn v-else outline color="primary" icon="map" label="校园地图" to="/map" />
      <q-btn flat color="primary" icon="edit_note" label="寻物登记" :to="{ name: 'report-new' }" />
    </div>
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

    <div class="section-title item-list-title">
      <h2 ref="resultsHeading" tabindex="-1" class="feed-results-heading">拾获物</h2>
      <q-btn-toggle v-if="!mapMode" v-model="browse.view" :options="viewOptions" no-caps unelevated
        color="white" text-color="primary" toggle-color="accent" toggle-text-color="accent-ink"
        class="feed-view-toggle" aria-label="招领视图" />
    </div>
    <div v-if="!mapMode" class="feed-filters" role="group" aria-label="认领状态">
      <q-chip v-for="filter in statusFilters" :key="filter.key" clickable role="button"
        :color="browse.status === filter.key ? 'accent' : 'white'"
        :text-color="browse.status === filter.key ? 'accent-ink' : 'primary'"
        :aria-pressed="browse.status === filter.key" @keydown.space.prevent @keyup.space.prevent="browse.status = filter.key"
        @click="browse.status = filter.key">{{ filter.label }}</q-chip>
    </div>
    <ItemTagWall v-if="wallView && displayedItems.length" :items="displayedItems" @select="feed.selectedId = $event" />
    <div v-else-if="displayedItems.length" class="item-list">
      <article v-for="item in displayedItems" :id="'item-' + item.id" :key="item.id" class="item-row"
        :class="{ 'item-selected': feed.selectedId === item.id }">
        <div class="item-row-heading">
          <h3>{{ item.name }}</h3>
          <ItemStatus :status="item.status" />
        </div>
        <button v-if="mapMode && item.area" type="button" class="item-row-place item-row-map-link"
          :aria-label="'在地图上查看' + item.area.label" @click="showOnMap(item.id)">
          <q-icon name="place" size="15px" aria-hidden="true" /><span>{{ item.area.label }}</span>
        </button>
        <div v-else class="item-row-place">
          <q-icon name="place" size="15px" aria-hidden="true" /><span>{{ item.area?.label ?? '区域未标注' }}</span>
        </div>
        <q-btn flat no-caps color="primary" label="详情" icon-right="chevron_right" class="item-row-details"
          :aria-label="'详情：' + item.name" aria-haspopup="dialog" @click="openPreview(item)" />
      </article>
    </div>
    <q-card v-else-if="feed.loaded && !feed.loading && !feed.error" flat bordered class="state-card">
      <q-icon name="inventory_2" size="30px" color="primary" />
      <p>{{ feed.filters.q || feed.filters.areaId || (!mapMode && browse.status !== 'all') ? '当前没有符合条件的拾获物。' : '暂时没有拾获物。' }}</p>
      <q-btn outline color="primary" label="登记寻物" :to="{ name: 'report-new' }" />
    </q-card>
    <ListLoading v-if="!displayedItems.length && (feed.loading || (!feed.loaded && !feed.error))" label="正在加载拾获物" />
    <q-card v-else-if="feed.error" flat bordered class="state-card">
      <q-icon name="error_outline" size="28px" color="negative" />
      <p role="alert">{{ feed.error }}</p>
      <q-btn outline color="primary" label="重试" @click="feed.load(!!feed.nextCursor, pageLimit)" />
    </q-card>
    <nav v-if="displayedItems.length && (currentPage > 1 || hasNextPage || feed.nextCursor)" class="feed-pagination" aria-label="拾获物分页">
      <q-btn outline no-caps color="primary" icon="chevron_left" label="上一页"
        :disable="currentPage === 1" @click="turnPage(currentPage - 1)" />
      <span class="feed-page-number" aria-live="polite">第 {{ currentPage }} 页<span v-if="lastPage"> / 共 {{ lastPage }} 页</span></span>
      <q-btn outline no-caps color="primary" icon-right="chevron_right" label="下一页"
        :disable="!hasNextPage" @click="turnPage(currentPage + 1)" />
    </nav>
    <q-btn unelevated color="accent" text-color="accent-ink" class="publish-fab" icon="add" label="我捡到了" to="/items/new" />
    <ItemPreviewDialog v-model="previewOpen" :item="previewItem" @open-full="feed.selectedId = $event" />
  </section>
</template>

<style scoped>
.feed-results-heading { scroll-margin-top: calc(var(--header-height) + 12px); }
.feed-pagination { display: grid; grid-template-columns: 1fr auto 1fr; align-items: center; gap: 8px; margin-block: 16px 6px; }
.feed-pagination > :first-child { justify-self: start; }
.feed-pagination > :last-child { justify-self: end; }
.feed-pagination .q-btn { padding-inline: 8px; }
.feed-pagination .q-btn :deep(.on-left) { margin-right: 2px; }
.feed-pagination .q-btn :deep(.on-right) { margin-left: 2px; }
.feed-page-number { color: var(--muted); font-size: 13px; white-space: nowrap; font-variant-numeric: tabular-nums; }
.item-list { border: 1px solid var(--border); border-radius: var(--radius-card); overflow: hidden; background: var(--surface); }
.item-row {
  display: grid;
  grid-template-columns: minmax(0, 1.5fr) minmax(0, 1fr) auto;
  align-items: center;
  gap: 4px 12px;
  min-height: 58px;
  padding: 8px 12px;
  scroll-margin-block: 74px;
}
.item-row + .item-row { border-top: 1px solid var(--border); }
.item-row.item-selected { background: var(--accent); color: var(--on-accent); }
.item-row-heading { display: flex; flex-wrap: wrap; align-items: center; gap: 4px 8px; min-width: 0; }
.item-row-heading h3 { margin: 0; font-size: 15px; line-height: 1.4; overflow-wrap: anywhere; }
.item-row-heading :deep(.q-chip) { margin: 0; }
.item-row-place { display: inline-flex; align-items: center; gap: 4px; min-width: 0; color: var(--muted); font-size: 13px; }
.item-row-place span { min-width: 0; overflow-wrap: anywhere; }
.item-row-map-link { border: 0; background: transparent; padding: 0; text-align: left; cursor: pointer; color: var(--primary); }
.item-row-map-link:hover span { text-decoration: underline; text-underline-offset: 2px; }
.item-row-details { grid-column: 3; justify-self: end; min-height: 44px; padding-inline: 8px; white-space: nowrap; }
.item-row-details :deep(.on-right) { margin-left: 2px; font-size: 18px; }
@media (max-width: 600px) {
  .item-row { grid-template-columns: minmax(0, 1fr) auto; gap: 2px 6px; }
  .item-row-details { grid-column: 2; grid-row: 1 / 3; }
}
</style>
