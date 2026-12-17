<script setup lang="ts">
import { RouterLink } from 'vue-router'

withDefaults(defineProps<{ title: string; icon: string; description?: string }>(), {
  description: '此功能暂未开放。',
})
</script>

<template>
  <section class="card state-card section-page">
    <span class="feature-icon"><q-icon :name="icon" size="29px" /></span>
    <h1>{{ title }}</h1>
    <p>{{ description }}</p>
    <RouterLink class="button secondary" to="/items"><q-icon name="arrow_back" size="19px" />返回首页</RouterLink>
  </section>
</template>
