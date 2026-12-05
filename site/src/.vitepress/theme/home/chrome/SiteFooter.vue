<script setup lang="ts">
import { footer } from '../content';
</script>

<template>
  <footer class="rd-footer">
    <div class="rd-box">
      <nav class="rd-footnav" aria-label="Footer">
        <a v-for="l in footer.links" :key="l.href" :href="l.href">{{ l.text }}</a>
      </nav>
      <p class="rd-marks rd-name">{{ footer.name }}</p>
      <p v-for="m in footer.marks" :key="m" class="rd-marks">{{ m }}</p>
      <p class="rd-marks">{{ footer.last }}</p>
    </div>
  </footer>
</template>
