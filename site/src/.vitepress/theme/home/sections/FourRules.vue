<script setup lang="ts">
import { rules } from '../content';
</script>

<template>
  <section class="rd-section rd-rules" aria-labelledby="sc-h">
    <div class="rd-box">
      <h2 id="sc-h" class="rd-h2s rv">{{ rules.headline }}</h2>
      <ol class="rd-grid22">
        <li v-for="(r, i) in rules.items" :key="r.title" class="rv" :style="{ '--i': i }">
          <span class="rd-bignum" aria-hidden="true">{{ i + 1 }}</span>
          <h3>{{ r.title }}</h3>
          <p>{{ r.body }}</p>
        </li>
      </ol>
    </div>
  </section>
</template>
