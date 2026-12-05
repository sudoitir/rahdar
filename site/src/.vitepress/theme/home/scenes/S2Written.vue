<script setup lang="ts">
import { illustration, s2 } from '../content';
import RoadSign from '../road/RoadSign.vue';

const lens = [46, 72, 58, 88, 100, 64];
</script>

<template>
  <section class="rd-scene rd-s2" data-scene="2" aria-labelledby="s2-h">
    <div class="rd-lane" data-lane>
      <RoadSign :lines="s2.sign" />
    </div>

    <div class="rd-copy">
      <RoadSign class="rd-sign-m" :lines="s2.sign" />
      <h2 id="s2-h" class="rd-h2 rv" style="--i: 0" tabindex="-1">{{ s2.headline }}</h2>
      <p class="rd-body rv" style="--i: 1">{{ s2.body }}</p>
      <a class="rd-link rv" style="--i: 2" :href="s2.link.href">{{ s2.link.text }}</a>
      <p class="rd-illus rv" style="--i: 3">{{ illustration }}</p>
    </div>

    <div class="rd-panel-area rv" style="--i: 2">
      <div class="rd-panel">
        <p class="rd-panel-head">
          <strong>{{ s2.topic }}</strong>
          <span>{{ s2.partition }}</span>
        </p>
        <table class="rd-table">
          <caption class="rd-sr">{{ s2.caption }}</caption>
          <thead>
            <tr><th v-for="h in s2.cols" :key="h" scope="col">{{ h }}</th></tr>
          </thead>
          <tbody>
            <tr v-for="(r, i) in s2.rows" :key="i" :class="{ 'is-sel': i === 2 }" :aria-current="i === 2 ? 'true' : undefined">
              <td v-for="(v, j) in r" :key="j">{{ v }}</td>
            </tr>
          </tbody>
        </table>
      </div>
    </div>
    <div class="rd-wide rd-plane-band" aria-hidden="true">
      <div class="rd-plane">
        <span v-for="(n, i) in lens" :key="i" class="rd-plane-line" :style="{ '--len': n + '%', '--i': i }" :data-stop="i === 4 ? '2' : undefined"></span>
      </div>
    </div>
    <p class="rd-sr">{{ s2.sr }}</p>
  </section>
</template>
