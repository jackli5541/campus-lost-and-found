<script setup lang="ts">
import { RouterLink } from 'vue-router'
import CandidateList from './CandidateList.vue'

defineProps<{ id: string }>()
</script>

<template>
  <section class="match-page">
    <RouterLink class="button secondary" :to="{ name: 'my-items' }">
      <q-icon name="arrow_back" size="20px" />
      返回我的发布
    </RouterLink>
    <h1>拾获物线索</h1>
    <CandidateList perspective="finder" :subject-id="id" />
  </section>
</template>
