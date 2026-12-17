<script setup lang="ts">
import { formatTime, type ItemCard } from '../services/items'
import { sharedItemStyle } from '../features/item-browse/itemTransitions'
import ItemStatus from './ItemStatus.vue'
import ItemPhoto from './ItemPhoto.vue'

defineProps<{ item: ItemCard; selected?: boolean; shared?: boolean }>()
defineEmits<{ select: [] }>()
</script>

<template>
  <q-card :id="'item-' + item.id" flat tag="article" class="item-tile item-tag glass-surface"
    :class="{ 'item-selected': selected, 'item-tag--claimed': item.status === 'CLAIMED' }">
    <q-item clickable role="link" :to="{ name: 'item-detail', params: { id: item.id } }" class="item-tile-main" @click="$emit('select')">
      <div class="item-tile-photo" :data-shared-photo="shared ? item.id : undefined"
        :style="shared && sharedItemStyle(item.id, 'photo') || undefined">
        <ItemPhoto :src="item.coverUrl" :alt="item.name" />
      </div>
      <div class="item-tile-info">
        <div class="item-meta"><ItemStatus :status="item.status" /></div>
        <h2 class="shared-item-title" :style="shared && sharedItemStyle(item.id, 'title') || undefined">{{ item.name }}</h2>
        <p class="item-excerpt">{{ item.publicDescription }}</p>
        <p class="item-meta"><span><q-icon name="place" size="15px" /> {{ item.area?.label ?? '区域未标注' }}</span></p>
        <p class="item-meta"><span>{{ item.publisher.nickname }}</span><time :datetime="item.publishedAt">{{ formatTime(item.publishedAt) }}</time></p>
      </div>
    </q-item>
    <q-card-actions v-if="$slots.actions" class="item-tile-actions"><slot name="actions" /></q-card-actions>
  </q-card>
</template>
