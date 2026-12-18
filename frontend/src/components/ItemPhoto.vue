<script setup lang="ts">
import { computed, ref, watch } from 'vue'

const props = defineProps<{ src?: string | null; alt: string; eager?: boolean; thumbnail?: boolean; fit?: 'cover' | 'contain' }>()
const failed = ref(false)
const source = computed(() => {
  if ((props.thumbnail || !props.eager) && props.src && /^\/api\/v1\/media\/[0-9a-f-]{36}\/content$/i.test(props.src)) {
    return props.src + '?size=thumbnail'
  }
  return props.src ?? undefined
})
watch(source, () => { failed.value = false })
</script>

<template>
  <q-img v-if="src && !failed" :src="source" :alt="alt" :loading="eager ? 'eager' : 'lazy'"
    :fit="fit ?? (eager ? 'contain' : 'cover')" no-transition @error="failed = true">
    <template #loading>
      <div class="photo-placeholder"><q-icon name="image" size="28px" /></div>
    </template>
  </q-img>
  <div v-else class="q-img photo-placeholder" role="img" :aria-label="alt + ' · 图片不可用'">
    <q-icon name="image_not_supported" size="28px" />
  </div>
</template>

