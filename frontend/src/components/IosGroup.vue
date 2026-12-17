<script setup lang="ts">
import GlassSurface from './GlassSurface.vue'
defineProps<{ title?: string }>()
</script>

<template>
  <section class="ios-group">
    <h2 v-if="title" class="ios-group-heading">{{ title }}</h2>
    <GlassSurface class="ios-group-list"><slot /></GlassSurface>
  </section>
</template>
