<script setup lang="ts">
defineProps<{ label: string; persistent?: boolean }>()
const open = defineModel<boolean>({ required: true })
</script>

<template>
  <q-dialog v-model="open" position="bottom" :persistent="persistent" :aria-label="label">
    <q-card class="ios-bottom-sheet glass-surface glass-surface--raised">
      <div class="ios-sheet-handle" aria-hidden="true" />
      <slot />
    </q-card>
  </q-dialog>
</template>
