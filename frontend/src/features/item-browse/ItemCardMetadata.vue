<script setup lang="ts">
import { formatTime, type ItemCard } from '../../services/items'

defineProps<{ item: ItemCard }>()

const compactTime = new Intl.DateTimeFormat('zh-CN', {
  year: 'numeric', month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit',
  hourCycle: 'h23', timeZone: 'Asia/Shanghai',
})
</script>

<template>
  <div class="card-metadata">
    <p class="card-description" :title="item.description || item.publicDescription">{{ item.description || item.publicDescription }}</p>
    <div class="card-publication">
      <span class="card-publisher" :title="item.publisher.nickname">{{ item.publisher.nickname }}</span>
      <time :datetime="item.publishedAt" :title="formatTime(item.publishedAt)">{{ compactTime.format(new Date(item.publishedAt)) }}</time>
    </div>
  </div>
</template>

<style scoped>
.card-metadata { min-width: 0; color: var(--glass-muted); font-size: 12px; line-height: 1.4; }
.card-description, .card-publisher { min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.card-description { margin: 0; }
.card-publication { display: flex; flex-wrap: wrap; align-items: baseline; gap: 1px 6px; margin-top: 2px; }
.card-publisher { max-width: 100%; }
.card-publication time { white-space: nowrap; font-variant-numeric: tabular-nums; }
</style>
