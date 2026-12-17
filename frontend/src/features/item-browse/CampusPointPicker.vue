<script setup lang="ts">
import { onMounted, onBeforeUnmount, ref, watch } from 'vue'
import AMapLoader from '@amap/amap-jsapi-loader'
import type { Area } from '../../services/items'
import { locateCurrentPosition, type MapPosition } from './mapLocation'

const props = defineProps<{ label: string; areas: Area[]; latitude: number | null; longitude: number | null; disabled?: boolean; suggestedAreaId?: number | null }>()
const emit = defineEmits<{ choose: [point: { latitude: number; longitude: number; areaId: number | null }] }>()
const container = ref<HTMLDivElement>()
const ready = ref(false)
const error = ref(false)
const locating = ref(false)
const locationMessage = ref('')
const locationError = ref(false)
const key = import.meta.env.VITE_AMAP_KEY?.trim()
let map: AMap.Map | undefined
let marker: AMap.Marker | undefined
let sdk: typeof AMap
let disposed = false
let timer: number | undefined
let locationAttempt = 0

function showPoint() {
  if (!map || props.latitude == null || props.longitude == null) return
  const position: [number, number] = [props.longitude, props.latitude]
  if (!marker) {
    marker = new sdk.Marker({ position })
    map.add(marker)
  } else marker.setPosition(position)
}
function choosePoint({ latitude, longitude }: MapPosition) {
  if (props.disabled || disposed) return
  const distance = (area: Area) => (area.latitude - latitude) ** 2 + ((area.longitude - longitude) * Math.cos(latitude * Math.PI / 180)) ** 2
  const nearest = [...props.areas].filter(area => Number.isFinite(area.latitude) && Number.isFinite(area.longitude)).sort((a, b) => distance(a) - distance(b))[0]
  emit('choose', { latitude, longitude, areaId: nearest?.id ?? null })
}
async function locate() {
  if (!map || locating.value || props.disabled || !ready.value) return
  const attempt = ++locationAttempt
  locating.value = true
  locationMessage.value = ''
  locationError.value = false
  try {
    const point = await locateCurrentPosition(sdk)
    if (disposed || attempt !== locationAttempt || props.disabled) return
    choosePoint(point)
    map.setZoomAndCenter(18, [point.longitude, point.latitude])
    locationMessage.value = point.accuracy != null
      ? `已定位，估计精度约 ${Math.round(point.accuracy)} 米，请核对并点击地图微调。`
      : '已定位，请核对并点击地图微调。'
  } catch (err) {
    if (!disposed && attempt === locationAttempt) {
      locationError.value = true
      locationMessage.value = err instanceof Error ? err.message : '无法定位，请手动选点。'
    }
  } finally { if (!disposed && attempt === locationAttempt) locating.value = false }
}
watch(() => [props.latitude, props.longitude], showPoint)
onMounted(async () => {
  if (!key) { error.value = true; return }
  timer = window.setTimeout(() => { if (!ready.value) error.value = true }, 12000)
  try {
    Object.assign(window, { _AMapSecurityConfig: { serviceHost: window.location.origin + '/_AMapService' } })
    sdk = await AMapLoader.load({ key, version: '2.0' })
    if (disposed || !container.value) return
    const suggested = props.areas.find(area => area.id === props.suggestedAreaId)
    const center: [number, number] = props.latitude != null && props.longitude != null
      ? [props.longitude, props.latitude] : suggested ? [suggested.longitude, suggested.latitude] : [120.7048, 27.9249]
    map = new sdk.Map(container.value, { center, zoom: 17, viewMode: '2D' })
    map.on('complete', () => { ready.value = true; error.value = false; window.clearTimeout(timer); showPoint() })
    map.on('click', (event: { lnglat: AMap.LngLat }) => {
      if (props.disabled) return
      ++locationAttempt
      locating.value = false
      locationMessage.value = ''
      choosePoint({ latitude: event.lnglat.getLat(), longitude: event.lnglat.getLng() })
    })
    showPoint()
  } catch { if (!disposed) error.value = true }
})
onBeforeUnmount(() => { disposed = true; ++locationAttempt; window.clearTimeout(timer); map?.destroy() })
</script>

<template>
  <div class="campus-point-picker">
    <div class="picker-heading">
      <strong>{{ label }}（必填）</strong>
    </div>
    <p class="muted">拖动、缩放地图，点击实际位置进行标记。公开发布后，标记将显示在校园地图上。</p>
    <div class="picker-wrap">
      <div ref="container" class="picker-map" :aria-label="label + '地图'" />
      <q-btn type="button" unelevated text-color="primary" icon="my_location" label="定位当前位置"
        class="picker-locate glass-surface glass-surface--raised" :disable="!ready || disabled" :loading="locating" @click="locate" />
    </div>
    <p v-if="error" role="alert" class="error-banner">地图暂不可用，请检查网络或地图配置后重新打开。</p>
    <p v-else-if="!ready" role="status" class="muted">正在加载地图…</p>
    <p v-if="locationMessage" :role="locationError ? 'alert' : 'status'" :class="locationError ? 'error-banner' : 'muted'">{{ locationMessage }}</p>
    <p v-if="latitude != null && longitude != null" role="status" class="point-confirm"><q-icon name="check_circle" /> 已标记位置（{{ latitude.toFixed(5) }}, {{ longitude.toFixed(5) }}）</p>
    <p v-else class="muted">尚未标记位置</p>
  </div>
</template>

<style scoped>
.campus-point-picker { display: grid; gap: 8px; min-width: 0; }
.campus-point-picker p { margin: 0; }
.picker-wrap { position: relative; }
.picker-map { height: 300px; background: #eef2ed; border: 1px solid #d5ded5; border-radius: 18px; overflow: hidden; }
.picker-locate { position: absolute; right: 10px; top: 10px; z-index: 3; min-height: 44px; --glass-radius: 22px; border-radius: 22px; }
.point-confirm { color: #18764e; font-size: .875rem; }
</style>
