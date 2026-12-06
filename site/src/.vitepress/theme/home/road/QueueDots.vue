<script setup lang="ts">
// A column of other messages on the road: 8 px, grey. Ours is larger and the only coloured mark.
defineProps<{ count: number }>();
</script>

<template>
  <div class="rd-queue" aria-hidden="true">
    <span v-for="i in count" :key="i" :style="{ '--i': i - 1 }"></span>
  </div>
</template>
