<script setup lang="ts">
import { s3 } from '../content';
import QueueDots from '../road/QueueDots.vue';
</script>

<template>
  <section class="rd-scene rd-s3" data-scene="3" aria-labelledby="s3-h">
    <div class="rd-lane" data-lane>
      <div class="rd-qwrap rd-qwrap-v">
        <span class="rd-marker">{{ s3.marker }}</span>
        <QueueDots :count="28" />
        <span class="rd-qstop" data-stop="3"></span>
      </div>
      <p class="rd-caption rd-qnote">{{ s3.dotsNote }}</p>
    </div>

    <div class="rd-copy">
      <h2 id="s3-h" class="rd-h2 rv" style="--i: 0">{{ s3.headline }}</h2>
      <p class="rd-body rv" style="--i: 1">{{ s3.body }}</p>
      <p class="rd-aside rv" style="--i: 2">{{ s3.aside }}</p>
    </div>

    <div class="rd-panel-area rv" style="--i: 2">
      <div class="rd-panel">
        <table class="rd-table">
          <caption class="rd-sr">{{ s3.caption }}</caption>
          <thead>
            <tr><th v-for="h in s3.cols" :key="h" scope="col">{{ h }}</th></tr>
          </thead>
          <tbody>
            <tr class="is-sel">
              <td>{{ s3.row[0] }}</td>
              <td>{{ s3.row[1] }}</td>
              <td>{{ s3.row[2] }}</td>
              <td><span class="rd-approx">≈</span> <span class="rd-num">{{ s3.row[3].replace('≈ ', '') }}</span></td>
            </tr>
          </tbody>
        </table>
        <p class="rd-caption">{{ s3.updated }}</p>
        <div class="rd-disabled">
          <button type="button" class="rd-btn rd-btn-ghost" disabled aria-describedby="s3-why">{{ s3.disabled }}</button>
          <p id="s3-why" class="rd-why">{{ s3.reason }}</p>
        </div>
      </div>
    </div>
    <div class="rd-wide rd-strip">
      <div class="rd-qwrap rd-qwrap-h">
        <span class="rd-marker">{{ s3.marker }}</span>
        <QueueDots :count="28" />
        <span class="rd-qstop" data-stop="3"></span>
      </div>
      <p class="rd-caption rd-qnote">{{ s3.dotsNote }}</p>
    </div>
    <p class="rd-sr">{{ s3.sr }}</p>
  </section>
</template>
