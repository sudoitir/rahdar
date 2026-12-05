<script setup lang="ts">
import { s4 } from '../content';
import RoadSign from '../road/RoadSign.vue';
import QueueDots from '../road/QueueDots.vue';
import NodeBoxes from './NodeBoxes.vue';
</script>

<template>
  <section class="rd-scene rd-s4" data-scene="4" aria-labelledby="s4-h">
    <div class="rd-lane" data-lane>
      <RoadSign :lines="s4.sign" />
      <QueueDots :count="4" />
      <span class="rd-qstop" data-stop="4"></span>
      <div class="rd-barrierwrap">
        <div class="rd-barrier"></div>
        <p class="rd-sign rd-blocked"><span>{{ s4.exchange }}</span><span class="rd-blocked-word">{{ s4.blocked }}</span></p>
      </div>
    </div>

    <div class="rd-copy">
      <RoadSign class="rd-sign-m" :lines="s4.sign" />
      <h2 id="s4-h" class="rd-h2 rv" style="--i: 0">{{ s4.headline }}</h2>
      <p class="rd-body rv" style="--i: 1">{{ s4.body }}</p>
      <p class="rd-honest rv" style="--i: 2">{{ s4.honest }}</p>
      <a class="rd-link rv" style="--i: 3" :href="s4.link.href">{{ s4.link.text }}</a>
    </div>

    <div class="rd-panel-area rv" style="--i: 2">
      <NodeBoxes live />
      <div class="rd-pair">
        <figure>
          <NodeBoxes state="raised" />
          <figcaption class="rd-caption">{{ s4.raised }}</figcaption>
        </figure>
        <figure>
          <NodeBoxes state="cleared" />
          <figcaption class="rd-caption">{{ s4.cleared }}</figcaption>
        </figure>
      </div>
    </div>
    <span class="rd-after" data-after></span>
    <p class="rd-sr">{{ s4.sr }}</p>
  </section>
</template>
