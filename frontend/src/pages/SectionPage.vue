<script setup lang="ts">
import PageBack from '../components/PageBack.vue'
import GlassSurface from '../components/GlassSurface.vue'

withDefaults(defineProps<{ title: string; icon: string; description?: string }>(), {
  description: '此功能暂未开放。',
})
</script>

<template>
  <GlassSurface as="section" class="state-card section-page">
    <span class="feature-icon"><q-icon :name="icon" size="29px" /></span>
    <h1>{{ title }}</h1>
    <p>{{ description }}</p>
    <PageBack fallback="/items" />
  </GlassSurface>
</template>
