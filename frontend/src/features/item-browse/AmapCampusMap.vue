<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref, watch } from 'vue'
import AMapLoader from '@amap/amap-jsapi-loader'
import type { Area } from '../../services/items'

const props = defineProps<{
  amapKey: string
  groups: { area: Area; items: readonly unknown[] }[]
  focusedArea: number | null
}>()
const emit = defineEmits<{ choose: [id: number]; unavailable: [] }>()

const container = ref<HTMLDivElement>()
const ready = ref(false)
const markers = new Map<number, { marker: AMap.Marker; button: HTMLButtonElement }>()
let map: AMap.Map | undefined
let sdk: typeof AMap
let timeout: number | undefined
let disposed = false
let fittedLocations = ''

function updateMarkers() {
  if (!map) return
  const ids = new Set<number>()
  for (const { area, items } of props.groups) {
    ids.add(area.id)
    const position: [number, number] = [area.longitude, area.latitude]
    let entry = markers.get(area.id)
    if (!entry) {
      const button = document.createElement('button')
      button.type = 'button'
      button.className = 'amap-area-marker'
      button.addEventListener('click', event => {
        event.stopPropagation()
        emit('choose', area.id)
      })
      const marker = new sdk.Marker({ content: button, position, anchor: 'center', bubble: false })
      map.add(marker)
      entry = { marker, button }
      markers.set(area.id, entry)
    } else {
      entry.marker.setPosition(position)
    }
    const selected = props.focusedArea === area.id
    entry.button.textContent = String(items.length)
    entry.button.title = area.label
    entry.button.setAttribute('aria-label', `${area.label}，${items.length} 件拾获物`)
    entry.button.setAttribute('aria-pressed', String(selected))
    entry.marker.setzIndex(selected ? 120 : 100)
  }
  for (const [id, { marker }] of markers) {
    if (ids.has(id)) continue
    map.remove(marker)
    markers.delete(id)
  }
  if (!ready.value) return
  const locations = JSON.stringify(props.groups.map(({ area }) => [area.id, area.longitude, area.latitude]))
  if (locations !== fittedLocations && markers.size) {
    fittedLocations = locations
    map.setFitView([...markers.values()].map(({ marker }) => marker), true, [50, 40, 50, 40], 17)
  }
}

watch(() => [props.groups, props.focusedArea], updateMarkers)
watch(() => props.focusedArea, id => {
  const position = id === null ? undefined : markers.get(id)?.marker.getPosition()
  if (ready.value && position) map?.panTo(position)
})

onMounted(async () => {
  timeout = window.setTimeout(() => emit('unavailable'), 12000)
  try {
    Object.assign(window, { _AMapSecurityConfig: { serviceHost: `${window.location.origin}/_AMapService` } })
    const loader = AMapLoader as typeof AMapLoader & { reset(): void }
    sdk = await loader.load({ key: props.amapKey, version: '2.0' }).catch((error: unknown) => {
      loader.reset()
      throw error
    })
    const firstArea = props.groups[0]?.area
    if (disposed || !container.value || !firstArea) return
    map = new sdk.Map(container.value, {
      center: [firstArea.longitude, firstArea.latitude], zoom: 16, viewMode: '2D',
    })
    map.on('complete', () => {
      if (disposed) return
      window.clearTimeout(timeout)
      ready.value = true
      updateMarkers()
    })
    updateMarkers()
  } catch {
    if (!disposed) emit('unavailable')
  }
})

onBeforeUnmount(() => {
  disposed = true
  window.clearTimeout(timeout)
  map?.destroy()
  markers.clear()
})
</script>

<template>
  <div class="amap-campus">
    <div ref="container" class="amap-campus-canvas" aria-label="校园区域高德地图" />
    <p v-if="!ready" class="amap-campus-loading" role="status">正在加载高德地图…</p>
  </div>
</template>
