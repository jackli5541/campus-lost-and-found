<script setup lang="ts" generic="T extends string | number">
defineProps<{ options: { value: T; label: string; icon?: string }[] }>()
const model = defineModel<T>({ required: true })
</script>

<template>
  <q-btn-toggle v-model="model" :options="options" class="ios-segmented" no-caps unelevated :ripple="false"
    color="white" text-color="secondary" toggle-color="white" toggle-text-color="primary" />
</template>
