<script setup lang="ts">
withDefaults(defineProps<{ icon?: string; title?: string; description: string; error?: boolean }>(), { icon: 'inventory_2' })
</script>

<template>
  <q-card flat class="ios-empty glass-surface" :role="error ? 'alert' : undefined">
    <q-icon :name="icon" class="ios-empty-icon" :class="{ 'text-negative': error }" aria-hidden="true" />
    <h2 v-if="title" class="ios-title">{{ title }}</h2>
    <p>{{ description }}</p>
    <slot />
  </q-card>
</template>
