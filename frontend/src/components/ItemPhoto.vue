<script setup lang="ts">
import { ref, watch } from 'vue'

const props = defineProps<{ src?: string | null; alt: string; eager?: boolean; fit?: 'cover' | 'contain' }>()
const failed = ref(false)
watch(() => props.src, () => { failed.value = false })
</script>

<template>
  <q-img v-if="src && !failed" :src="src" :alt="alt" :loading="eager ? 'eager' : 'lazy'"
    :fit="fit ?? (eager ? 'contain' : 'cover')" no-transition @error="failed = true">
    <template #loading>
      <div class="photo-placeholder"><q-icon name="image" size="28px" /></div>
    </template>
  </q-img>
  <div v-else class="q-img photo-placeholder" role="img" :aria-label="alt + ' · 图片不可用'">
    <q-icon name="image_not_supported" size="28px" />
  </div>
</template>
