<script setup lang="ts">
import ItemPhoto from '../../components/ItemPhoto.vue'
import ItemStatus from '../../components/ItemStatus.vue'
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
        <span class="tag-wall-rail" aria-hidden="true" />
        <div class="tag-wall-swing">
          <span class="tag-wall-rope" aria-hidden="true" />
          <q-item :id="'item-' + item.id" clickable :to="{ name: 'item-detail', params: { id: item.id } }"
            class="tag-wall-item" :aria-labelledby="'tag-title-' + item.id" :aria-describedby="'tag-meta-' + item.id"
            @dragstart.prevent @pointerdown="motion.pointerDown(item.id, $event)"
            @pointermove="motion.pointerMove(item.id, $event)" @pointerup="motion.pointerEnd(item.id, $event)"
            @pointercancel="motion.pointerEnd(item.id, $event)" @lostpointercapture.self="motion.pointerEnd(item.id, $event)"
            @pointerleave="motion.pointerLeave(item.id, $event)" @click.capture="motion.guardClick(item.id, $event)"
            @click="$emit('select', item.id)">
            <div class="tag-wall-photo" :data-shared-photo="item.id" :style="sharedItemStyle(item.id, 'photo')">
              <ItemPhoto :src="item.coverUrl" :alt="item.name" fit="contain" />
            </div>
            <div class="tag-wall-info">
              <h3 :id="'tag-title-' + item.id" class="tag-wall-name" :style="sharedItemStyle(item.id, 'title')">{{ item.name }}</h3>
              <div :id="'tag-meta-' + item.id" class="tag-wall-meta">
                <span class="tag-wall-place"><q-icon name="place" size="16px" aria-hidden="true" />
                  <span>{{ item.area?.label ?? '区域未标注' }}</span>
                </span>
                <div class="tag-wall-bottom">
                  <ItemStatus :status="item.status" />
                  <q-icon name="arrow_forward" size="16px" class="tag-wall-arrow" aria-hidden="true" />
                </div>
              </div>
            </div>
          </q-item>
        </div>
      </div>
    </div>
  </section>
</template>

<style scoped>
.tag-wall {
  --rail-gap: 19px;
  --tag-gap: 16px;
  border: 1px solid var(--border);
  border-radius: var(--radius-card);
  padding: clamp(10px, 3vw, 22px);
  isolation: isolate;
  background: radial-gradient(circle, var(--border) 1px, transparent 1.2px) 0 0 / 16px 16px, var(--surface);
}
.tag-wall-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: var(--rail-gap) var(--tag-gap);
}
.tag-wall-slot { position: relative; display: grid; padding-top: 3px; min-width: 0; }
.tag-wall-slot:focus-within, .tag-wall-slot:hover { z-index: 1; }
.tag-wall-slot[data-moving] { z-index: 2; }
.tag-wall-slot[data-foreground] { z-index: 3; }
.tag-wall-rail {
  position: absolute;
  inset: 4px calc(var(--tag-gap) / -2) auto;
  height: 4px;
  border-radius: 4px;
  background: var(--open-container);
  box-shadow: inset 0 -1px 0 var(--border);
}
.tag-wall-swing {
  position: relative;
  display: grid;
  min-width: 0;
  padding-top: 15px;
  transform-origin: 50% 3px;
  transform: rotate(0);
}
.tag-wall-slot[data-moving] > .tag-wall-swing { will-change: transform; }
.tag-wall-rope {
  position: absolute;
  z-index: 1;
  top: 2px;
  left: 50%;
  width: 8px;
  height: 20px;
  border-radius: 7px;
  background: var(--open-ink);
  border: 1px solid var(--canvas);
  transform: translateX(-50%);
}
.tag-wall-item {
  display: grid;
  grid-template-rows: auto 1fr;
  grid-template-columns: minmax(0, 1fr);
  align-items: stretch;
  padding: 6px;
  min-width: 0;
  border: 1px solid var(--border);
  border-radius: var(--radius-card);
  background: var(--canvas);
  color: var(--ink);
  box-shadow: 0 3px 9px rgb(0 29 53 / 9%);
  transition: box-shadow 160ms ease, border-color 160ms ease;
}
.tag-wall-item:hover, .tag-wall-item:focus-visible {
  border-color: var(--primary);
  box-shadow: 0 5px 14px rgb(0 29 53 / 15%);
}
.tag-wall-grid--moving .tag-wall-item { touch-action: pan-y; user-select: none; }
.tag-wall-photo { aspect-ratio: 4 / 3; width: 100%; border-radius: var(--radius-control); overflow: hidden; background: var(--surface); }
.tag-wall-photo > :deep(.q-img) { width: 100%; height: 100%; }
.tag-wall-info { display: flex; flex-direction: column; justify-content: space-between; gap: 6px; min-width: 0; padding: 8px 4px 5px; }
.tag-wall-name {
  display: -webkit-box;
  overflow: hidden;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 2;
  margin: 0;
  font-size: clamp(14px, 3.3vw, 17px);
  line-height: 1.4;
  font-weight: 750;
  overflow-wrap: anywhere;
}
.tag-wall-meta { display: grid; gap: 7px; min-width: 0; }
.tag-wall-place, .tag-wall-bottom { display: flex; align-items: center; gap: 4px; min-width: 0; }
.tag-wall-place { align-items: flex-start; color: var(--muted); font-size: 12px; line-height: 1.4; }
.tag-wall-place > .q-icon { flex: 0 0 auto; }
.tag-wall-place span { min-width: 0; overflow-wrap: anywhere; }
.tag-wall-bottom { justify-content: space-between; }
.tag-wall-item :deep(.item-status) { font-size: 12px; }
.tag-wall-arrow { color: var(--primary); flex: 0 0 auto; }
@media (min-width: 560px) {
  .tag-wall { --tag-gap: 22px; }
  .tag-wall-item { padding: 8px; }
  .tag-wall-info { padding: 10px 6px 7px; }
  .tag-wall-place { font-size: 13px; }
}
@media (max-width: 359px) {
  .tag-wall-grid { grid-template-columns: minmax(0, 1fr); }
}
</style>

