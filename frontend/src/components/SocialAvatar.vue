<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import type { PublicPerson } from '../services/social'

const props = defineProps<{ person: PublicPerson; size?: string }>()
const failed = ref(false)
const initial = computed(() => [...props.person.nickname][0] ?? '')
const source = computed(() => {
  const url = props.person.avatarUrl
  return url && /^\/api\/v1\/media\/[0-9a-f-]{36}\/content$/i.test(url) ? url + '?size=thumbnail' : url
})

watch(() => props.person.avatarUrl, () => {
  failed.value = false
})
</script>

<template>
  <q-avatar :size="size ?? '40px'" class="social-avatar" aria-hidden="true">
    <img v-if="source && !failed" :src="source" alt="" decoding="async" @error="failed = true" />
    <span v-else>{{ initial }}</span>
  </q-avatar>
</template>

<style scoped>
.social-avatar { background: var(--accent); color: var(--primary); font-weight: 750; }
.social-avatar img { object-fit: cover; }
</style>
