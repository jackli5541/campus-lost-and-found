<script setup lang="ts">
import PageBack from '../../components/PageBack.vue'
import CandidateList from './CandidateList.vue'

defineProps<{ id: string }>()
</script>

<template>
  <section class="match-page">
    <PageBack :fallback="{ name: 'my-items' }" />
    <h1>拾获物线索</h1>
    <CandidateList perspective="finder" :subject-id="id" />
  </section>
</template>
