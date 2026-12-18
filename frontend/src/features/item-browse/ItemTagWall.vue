<script setup lang="ts">
import ItemPhoto from '../../components/ItemPhoto.vue'
import ItemStatus from '../../components/ItemStatus.vue'
import ItemCardMetadata from './ItemCardMetadata.vue'
import type { ItemCard } from '../../services/items'
import { sharedItemStyle } from './itemTransitions'
import { useTagWallMotion } from './useTagWallMotion'

defineProps<{ items: ItemCard[] }>()
defineEmits<{ select: [id: string] }>()

const motion = useTagWallMotion()
</script>

<template>
  <section class="tag-wall" aria-label="挂签墙">
    <div class="tag-wall-grid" :class="{ 'tag-wall-grid--moving': motion.enabled.value }">
      <div v-for="item in items" :key="item.id" :ref="slot => motion.bindSlot(item.id, slot)" class="tag-wall-slot">
        <span class="tag-wall-rail glass-surface" aria-hidden="true" />
        <div class="tag-wall-swing">
          <span class="tag-wall-rope" aria-hidden="true" />
          <q-item :id="'item-' + item.id" clickable :to="{ name: 'item-detail', params: { id: item.id } }"
            class="tag-wall-item glass-surface" :class="{ 'tag-wall-item--claimed': item.status === 'CLAIMED' }"
            :aria-labelledby="'tag-title-' + item.id" :aria-describedby="'tag-meta-' + item.id"
            @dragstart.prevent @pointerdown="motion.pointerDown(item.id, $event)"
            @pointermove="motion.pointerMove(item.id, $event)" @pointerup="motion.pointerEnd(item.id, $event)"
            @pointercancel="motion.pointerEnd(item.id, $event)" @lostpointercapture.self="motion.pointerEnd(item.id, $event)"
            @pointerleave="motion.pointerLeave(item.id, $event)" @click.capture="motion.guardClick(item.id, $event)"
            @click="$emit('select', item.id)">
            <span class="tag-wall-hole" aria-hidden="true" />
            <div class="tag-wall-photo" :data-shared-photo="item.id" :style="sharedItemStyle(item.id, 'photo')">
              <ItemPhoto :src="item.coverUrl" :alt="item.name" fit="contain" />
            </div>
            <div class="tag-wall-info">
              <h3 :id="'tag-title-' + item.id" class="tag-wall-name" :style="sharedItemStyle(item.id, 'title')">{{ item.name }}</h3>
              <div :id="'tag-meta-' + item.id" class="tag-wall-meta">
                <span class="tag-wall-place">{{ item.area?.label ?? '区域未标注' }}</span>
                <ItemStatus :status="item.status" />
              </div>
              <ItemCardMetadata :item="item" />
            </div>
          </q-item>
        </div>
      </div>
    </div>
  </section>
</template>

<style scoped>
.tag-wall {
  --rail-gap: 22px;
  --tag-gap: 16px;
  padding: 6px 0 0;
  isolation: isolate;
}
.tag-wall-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: var(--rail-gap) var(--tag-gap);
}
.tag-wall-slot { position: relative; display: grid; min-width: 0; }
.tag-wall-slot:focus-within, .tag-wall-slot:hover { z-index: 1; }
.tag-wall-slot[data-moving] { z-index: 2; }
.tag-wall-slot[data-foreground] { z-index: 3; }
.tag-wall-rail {
  display: none;
  position: absolute;
  inset: -5px auto auto calc(var(--tag-gap) / -2);
  width: calc(200% + var(--tag-gap) * 2);
  height: 10px;
  --glass-radius: 5px;
}
.tag-wall-slot:nth-child(2n + 1) .tag-wall-rail { display: block; }
.tag-wall-swing {
  position: relative;
  display: grid;
  min-width: 0;
  padding-top: 26px;
  transform-origin: 50% 0;
  transform: rotate(0);
  --tag-rest-angle: 1.5deg;
}
.tag-wall-slot:nth-child(2n) .tag-wall-swing { --tag-rest-angle: -1.5deg; }
.tag-wall-slot:nth-child(3n) .tag-wall-swing { --tag-rest-angle: -1deg; }
.tag-wall-slot[data-moving] > .tag-wall-swing { will-change: transform; }
.tag-wall-rope {
  position: absolute;
  z-index: 1;
  top: 0;
  left: calc(50% - 1px);
  width: 2px;
  height: 40px;
  background: #6f7690;
  pointer-events: none;
}
.tag-wall-item {
  display: grid;
  grid-template-rows: auto auto 1fr;
  grid-template-columns: minmax(0, 1fr);
  align-items: stretch;
  padding: 10px;
  min-width: 0;
  --glass-radius: 26px;
  transition: box-shadow 160ms ease;
}
.tag-wall-item:hover, .tag-wall-item:focus-visible {
  outline: 2px solid var(--glass-accent);
  outline-offset: 2px;
}
.tag-wall-item::after { rotate: var(--tag-rest-angle); transform-origin: 50% 0; }
.tag-wall-hole { position: relative; z-index: 2; width: 12px; height: 12px; margin: 0 auto 8px; border-radius: 6px; background: #fff; box-shadow: inset 0 1px 3px rgb(20 30 70 / 45%); }
.tag-wall-grid--moving .tag-wall-item { touch-action: pan-y; user-select: none; }
.tag-wall-photo { height: clamp(96px, 29vw, 112px); width: 100%; border-radius: 18px; overflow: hidden; background: rgb(255 255 255 / 40%); }
.tag-wall-photo > :deep(.q-img) { width: 100%; height: 100%; }
.tag-wall-photo :deep(.photo-placeholder) { background: transparent; }
.tag-wall-info { display: flex; flex-direction: column; gap: 3px; min-width: 0; padding: 10px 4px 2px; }
.tag-wall-name {
  display: -webkit-box;
  overflow: hidden;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 2;
  margin: 0;
  font-size: 15px;
  line-height: 1.4;
  font-weight: 700;
  overflow-wrap: anywhere;
}
.tag-wall-meta { display: flex; flex-wrap: wrap; align-items: baseline; gap: 0 4px; min-width: 0; color: #3a3a42; font-size: 12px; line-height: 1.4; }
.tag-wall-place { min-width: 0; overflow-wrap: anywhere; }
.tag-wall-item :deep(.item-status) { font-size: 12px; padding: 0; min-height: 0; height: auto; background: transparent; color: inherit; font-weight: 400; }
.tag-wall-item :deep(.item-status::before) { content: '·'; margin-right: 4px; }
.tag-wall-item :deep(.item-status .q-icon) { display: none; }
.tag-wall-item--claimed :deep(.tag-wall-photo .q-img) { filter: saturate(.55); }
.tag-wall-item--claimed :deep(.item-status.claimed) { color: var(--claimed-ink); font-weight: 600; }
@container (min-width: 600px) {
  .tag-wall { --tag-gap: 24px; --rail-gap: 28px; }
  .tag-wall-grid { grid-template-columns: repeat(3, minmax(0, 1fr)); }
  .tag-wall-slot:nth-child(2n + 1) .tag-wall-rail { display: none; }
  .tag-wall-slot:nth-child(3n + 1) .tag-wall-rail { display: block; width: calc(300% + var(--tag-gap) * 3); }
  .tag-wall-photo { height: clamp(148px, 18vw, 180px); }
}
@container (max-width: 320px) {
  .tag-wall { --tag-gap: 12px; }
  .tag-wall-item { padding: 8px; }
  .tag-wall-info { padding-inline: 2px; }
}
</style>

