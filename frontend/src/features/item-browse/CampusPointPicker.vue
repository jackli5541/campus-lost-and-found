<script setup lang="ts">
import { onMounted, onBeforeUnmount, ref, watch } from 'vue'
import AMapLoader from '@amap/amap-jsapi-loader'
import type { Area } from '../../services/items'

const props = defineProps<{ label: string; areas: Area[]; latitude: number | null; longitude: number | null; disabled?: boolean; suggestedAreaId?: number | null }>()
const emit = defineEmits<{ choose: [point: { latitude: number; longitude: number; areaId: number | null }] }>()
const container = ref<HTMLDivElement>()
const ready = ref(false)
const error = ref(false)
const key = import.meta.env.VITE_AMAP_KEY?.trim()
let map: AMap.Map | undefined
let marker: AMap.Marker | undefined
let sdk: typeof AMap
let disposed = false
let timer: number | undefined

function showPoint() {
  if (!map || props.latitude == null || props.longitude == null) return
  const position: [number, number] = [props.longitude, props.latitude]
  if (!marker) {
    marker = new sdk.Marker({ position })
    map.add(marker)
  } else marker.setPosition(position)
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
      const latitude = event.lnglat.getLat(), longitude = event.lnglat.getLng()
      const distance = (area: Area) => (area.latitude - latitude) ** 2 + ((area.longitude - longitude) * Math.cos(latitude * Math.PI / 180)) ** 2
      const nearest = [...props.areas].filter(area => Number.isFinite(area.latitude) && Number.isFinite(area.longitude)).sort((a, b) => distance(a) - distance(b))[0]
      emit('choose', { latitude, longitude, areaId: nearest?.id ?? null })
    })
    showPoint()
  } catch { if (!disposed) error.value = true }
})
onBeforeUnmount(() => { disposed = true; window.clearTimeout(timer); map?.destroy() })
</script>

<template>
  <div class="campus-point-picker">
    <strong>{{ label }}（必填）</strong>
    <p class="muted">拖动、缩放地图，点击实际位置进行标记。公开发布后，标记将显示在校园地图上。</p>
    <div ref="container" class="picker-map" :aria-label="label + '地图'" />
    <p v-if="error" role="alert" class="error-banner">地图暂不可用，请检查网络或地图配置后重新打开。</p>
    <p v-else-if="!ready" role="status" class="muted">正在加载地图…</p>
    <p v-if="latitude != null && longitude != null" role="status" class="point-confirm">✓ 已标记位置（{{ latitude.toFixed(5) }}, {{ longitude.toFixed(5) }}）</p>
    <p v-else class="muted">尚未标记位置</p>
  </div>
</template>

<style scoped>
.campus-point-picker { display: grid; gap: 8px; min-width: 0; }
.campus-point-picker p { margin: 0; }
.picker-map { height: 300px; background: #eef2ed; border: 1px solid #d5ded5; border-radius: 12px; overflow: hidden; }
.point-confirm { color: #18764e; font-size: .875rem; }
</style>
