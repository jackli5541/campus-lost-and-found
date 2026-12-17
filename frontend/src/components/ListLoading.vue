<script setup lang="ts">
withDefaults(defineProps<{ label: string; rows?: number }>(), { rows: 2 })
</script>

<template>
  <div class="list-feedback" role="status" :aria-label="label" aria-busy="true">
    <q-card v-for="index in rows" :key="index" flat bordered class="list-loading row no-wrap items-center q-gutter-x-md" aria-hidden="true">
      <q-skeleton type="rect" size="56px" style="border-radius: var(--radius-control)" />
      <div class="col">
        <q-skeleton type="text" width="44%" />
        <q-skeleton type="text" width="82%" />
      </div>
    </q-card>
  </div>
</template>
