<script setup lang="ts">
import ItemPhoto from '../../components/ItemPhoto.vue'
import ItemStatus from '../../components/ItemStatus.vue'
import { formatTime, type ItemCard } from '../../services/items'

defineProps<{ item?: ItemCard }>()
const open = defineModel<boolean>({ required: true })
defineEmits<{ 'open-full': [id: string] }>()
</script>

<template>
  <q-dialog v-model="open" :position="$q.screen.lt.sm ? 'bottom' : 'standard'" aria-labelledby="item-preview-title">
    <q-card v-if="item" class="item-preview glass-surface glass-surface--raised">
      <header class="item-preview-header">
        <h2 id="item-preview-title">{{ item.name }}</h2>
        <q-btn flat round dense icon="close" aria-label="关闭详情" @click="open = false" />
      </header>
      <div class="item-preview-body">
        <div class="item-preview-photo">
          <ItemPhoto :key="item.id" :src="item.coverUrl" :alt="item.name" eager />
        </div>
        <div class="item-preview-meta">
          <ItemStatus :status="item.status" />
          <span><q-icon name="place" class="ios-small-icon" aria-hidden="true" /> {{ item.area?.label ?? '区域未标注' }}</span>
          <span>{{ item.publisher.nickname }}</span>
          <time :datetime="item.publishedAt">{{ formatTime(item.publishedAt) }} 发布</time>
        </div>
        <p class="item-preview-description">{{ item.publicDescription }}</p>
      </div>
      <q-card-actions align="right" class="item-preview-actions">
        <q-btn outline color="primary" label="打开完整详情" :to="{ name: 'item-detail', params: { id: item.id } }"
          @click="$emit('open-full', item.id)" />
      </q-card-actions>
    </q-card>
  </q-dialog>
</template>

<style scoped>
.item-preview {
  display: flex;
  flex-direction: column;
  width: min(100%, 540px);
  max-height: min(760px, calc(100dvh - 32px));
}
.item-preview-header { display: flex; align-items: flex-start; justify-content: space-between; gap: var(--ios-space-3); padding: var(--ios-space-3); }
.item-preview-header h2 { margin: 0; padding-top: var(--ios-space-1); font-size: var(--ios-title); line-height: 1.4; overflow-wrap: anywhere; }
.item-preview-body { min-height: 0; overflow-y: auto; overscroll-behavior: contain; padding: 0 var(--ios-space-3) var(--ios-space-3); }
.item-preview-photo { height: clamp(160px, 55vw, 300px); border-radius: var(--radius-control); overflow: hidden; background: var(--canvas); }
.item-preview-photo > :deep(.q-img) { height: 100%; }
.item-preview-meta { display: flex; flex-wrap: wrap; align-items: center; gap: var(--ios-space-2) var(--ios-space-3); margin-block: var(--ios-space-3) var(--ios-space-2); color: var(--muted); font-size: var(--ios-caption); }
.item-preview-meta :deep(.q-chip) { margin: 0; }
.item-preview-description { margin: 0; white-space: pre-line; overflow-wrap: anywhere; }
.item-preview-actions { padding: var(--ios-space-2) var(--ios-space-3); padding-bottom: calc(var(--ios-space-2) + env(safe-area-inset-bottom, 0px)); border-top: 1px solid var(--border); }
</style>
