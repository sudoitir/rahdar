<script setup lang="ts">
defineProps<{ lines: readonly string[] }>();
</script>

<template>
  <p class="rd-sign">
    <span v-for="(l, i) in lines" :key="i">{{ l }}</span>
  </p>
</template>
