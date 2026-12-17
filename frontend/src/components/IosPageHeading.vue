<script setup lang="ts">
defineProps<{ title: string; description?: string }>()
</script>

<template>
  <header class="ios-page-heading">
    <div>
      <h1 class="ios-large-title">{{ title }}</h1>
      <p v-if="description">{{ description }}</p>
    </div>
    <slot />
  </header>
</template>
