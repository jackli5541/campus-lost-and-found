<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import type { PublicPerson } from '../services/social'

const props = defineProps<{ person: PublicPerson; size?: string }>()
const failed = ref(false)
const initial = computed(() => [...props.person.nickname][0] ?? '')

watch(() => props.person.avatarUrl, () => {
  failed.value = false
})
</script>

<template>
  <q-avatar :size="size ?? '40px'" class="social-avatar" aria-hidden="true">
    <img v-if="person.avatarUrl && !failed" :src="person.avatarUrl" alt="" @error="failed = true" />
    <span v-else>{{ initial }}</span>
  </q-avatar>
</template>

<style scoped>
.social-avatar { background: var(--accent); color: var(--primary); font-weight: 750; }
.social-avatar img { object-fit: cover; }
</style>