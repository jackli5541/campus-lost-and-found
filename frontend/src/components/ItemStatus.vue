<script setup lang="ts">
import { computed } from 'vue'
import type { ItemStatus } from '../services/items'

const props = defineProps<{ status: ItemStatus }>()
const display = computed(() => ({
  OPEN: { label: '待认领', icon: 'schedule' },
  HANDOVER: { label: '待交接', icon: 'handshake' },
  CLAIMED: { label: '已认领', icon: 'check_circle_outline' },
}[props.status]))
</script>

<template>
  <q-chip dense class="item-status" :class="status.toLowerCase()">
    <q-icon :name="display.icon" size="16px" />{{ display.label }}
  </q-chip>
</template>
