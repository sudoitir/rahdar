<script setup lang="ts">
import { hero } from '../content';
import { tier } from '../motion';

function follow() {
  const h = document.getElementById('s2-h');
  if (!h) return;
  h.scrollIntoView({ behavior: tier.value === 'still' ? 'auto' : 'smooth', block: 'start' });
  h.focus({ preventScroll: true });
}
</script>

<template>
  <section class="rd-scene rd-s1" data-scene="1" aria-labelledby="s1-h">
    <div class="rd-hero-copy">
      <p class="rd-eyebrow load" style="--i: 0">{{ hero.eyebrow }}</p>
      <h1 id="s1-h" class="rd-display">
        <span v-for="(l, i) in hero.lines" :key="l" class="rd-line load" :style="{ '--i': i + 1 }">{{ l }}</span>
      </h1>
      <p class="rd-lead load" style="--i: 4">{{ hero.lead }}</p>
      <div class="rd-actions load" style="--i: 5">
        <button type="button" class="rd-btn" @click="follow">{{ hero.follow }}</button>
        <a class="rd-textlink" href="#install">{{ hero.install }}</a>
        <a class="rd-textlink" href="#screens">{{ hero.screens }}</a>
      </div>
    </div>

    <div class="rd-lane rd-lane-h" data-lane>
      <span class="rd-pill rd-pill-start" data-stopwrap><i class="rd-seat" data-stop="1"></i>checkout</span>
      <p v-for="(w, i) in hero.waypoints" :key="w" class="rd-sign rd-waypoint" :style="{ '--n': i }">
        <span>{{ w }}</span>
      </p>
      <p class="rd-roadcap" :title="hero.captionFull">{{ hero.caption }}</p>
    </div>
    <p class="rd-sr">{{ hero.sr }} {{ hero.captionFull }}</p>

    <ul class="rd-support">
      <li v-for="s in hero.support" :key="s">{{ s }}</li>
    </ul>
  </section>
</template>
