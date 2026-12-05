<script setup lang="ts">
// A product capture, always 16:10 (1600 x 1000), on its mat, in the reader's scheme.
defineProps<{ id: string; alt: string; dir?: string; eager?: boolean }>();
</script>

<template>
  <div class="rd-frame">
    <div class="rd-frame-in">
      <img class="rd-shot-light" :src="'/img/' + (dir ?? 'readme') + '/' + id + '-light.webp'" :alt="alt" width="1600" height="1000" :loading="eager ? 'eager' : 'lazy'" decoding="async" />
      <img class="rd-shot-dark" :src="'/img/' + (dir ?? 'readme') + '/' + id + '-dark.webp'" :alt="alt" width="1600" height="1000" :loading="eager ? 'eager' : 'lazy'" decoding="async" />
      <slot name="overlay" />
    </div>
  </div>
</template>
