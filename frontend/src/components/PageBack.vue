<script setup lang="ts">
import { useRoute, useRouter, type RouteLocationRaw } from 'vue-router'
import { useAuthStore } from '../stores/auth'

const props = withDefaults(defineProps<{ fallback: RouteLocationRaw; label?: string }>(), { label: '返回' })
const auth = useAuthStore()
const route = useRoute()
const router = useRouter()

function goBack() {
  const previous = router.options.history.state.back
  if (typeof previous === 'string' && previous.startsWith('/') && !previous.startsWith('//')) {
    const target = router.resolve(previous)
    if (target.name && target.fullPath !== route.fullPath &&
        (!target.meta.private || auth.status === 'user') &&
        (!target.meta.guests || auth.status !== 'user')) {
      router.back()
      return
    }
  }
  void router.replace(props.fallback)
}
</script>

<template>
  <q-btn color="primary" flat icon="arrow_back" :label="label" class="page-back glass-surface glass-surface--raised" @click="goBack" />
</template>
