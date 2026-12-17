<script setup lang="ts">
withDefaults(defineProps<{ as?: 'div' | 'section' | 'article' | 'span'; raised?: boolean }>(), { as: 'div' })
</script>

<template>
  <component :is="as" class="glass-surface" :class="{ 'glass-surface--raised': raised }">
    <slot />
  </component>
</template>
