<script setup lang="ts">
import { systems } from '../content';
</script>

<template>
  <section class="rd-section rd-systems" aria-labelledby="sb-h">
    <div class="rd-box">
      <h2 id="sb-h" class="rd-h2s rv">{{ systems.headline }}</h2>
      <div class="rd-cols3">
        <article v-for="(s, i) in systems.items" :key="s.name" class="rv" :style="{ '--i': i }">
          <h3>{{ s.name }}</h3>
          <p class="rd-version">{{ s.version }}</p>
          <p>{{ s.body }}</p>
          <p class="rd-links"><a v-for="l in s.links" :key="l.href + l.text" class="rd-link" :href="l.href">{{ l.text }}</a></p>
        </article>
      </div>
      <p class="rd-fine">
        {{ systems.openbroker.before }}<a :href="systems.openbroker.href">{{ systems.openbroker.link }}</a>{{ systems.openbroker.after }}
      </p>
    </div>
  </section>
</template>
