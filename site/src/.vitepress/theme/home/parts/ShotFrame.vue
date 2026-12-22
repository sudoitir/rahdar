<script setup lang="ts">
// A product capture, always 16:10, in the reader's scheme.
// Lazy, so the browser never fetches the scheme that is not shown.
defineProps<{ id: string; alt: string }>();
</script>

<template>
  <div class="rd-frame">
      <img class="rd-shot-light" :src="'/img/readme/' + id + '-light.webp'" :alt="alt" width="1600" height="1000" loading="lazy" decoding="async" />
      <img class="rd-shot-dark" :src="'/img/readme/' + id + '-dark.webp'" :alt="alt" width="1600" height="1000" loading="lazy" decoding="async" />
  </div>
</template>
