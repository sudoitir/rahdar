<script setup lang="ts">
import { also } from '../content';
</script>

<template>
  <section class="rd-section rd-also" aria-label="Also there">
    <div class="rd-box">
      <p class="rd-alsop">{{ also.lead }}<template v-for="(l, i) in also.links" :key="l.text"><a :href="l.href">{{ l.text }}</a>{{ i < also.links.length - 1 ? ', ' : '.' }}</template></p>
    </div>
  </section>
</template>
