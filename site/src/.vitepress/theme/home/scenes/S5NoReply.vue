<script setup lang="ts">
import { s5 } from '../content';
import RoadSign from '../road/RoadSign.vue';
import QueueDots from '../road/QueueDots.vue';
</script>

<template>
  <section class="rd-scene rd-s5" data-scene="5" aria-labelledby="s5-h">
    <div class="rd-lane" data-lane>
      <RoadSign :lines="s5.sign" />
      <span class="rd-forkmark" data-fork></span>
      <QueueDots :count="5" />
      <span class="rd-qstop" data-stop="5"></span>
      <div class="rd-timer">
        <svg viewBox="0 0 28 28" width="28" height="28" aria-hidden="true">
          <circle class="rd-arc" cx="14" cy="14" r="11" pathLength="100" />
        </svg>
        <span class="rd-timer-a">{{ s5.timer }}</span>
        <span class="rd-timer-b">{{ s5.timerDone }}</span>
      </div>
    </div>

    <div class="rd-copy">
      <RoadSign class="rd-sign-m" :lines="s5.sign" />
      <h2 id="s5-h" class="rd-h2 rv" style="--i: 0">{{ s5.headline }}</h2>
      <p class="rd-body rv" style="--i: 1">{{ s5.body }}</p>
      <p class="rd-timer-m">{{ s5.timerDone }}</p>
      <dl class="rd-trace beat">
        <div>
          <dt>{{ s5.trace.id }}</dt>
          <dd><strong>{{ s5.trace.status }}</strong>, {{ s5.trace.expected }}</dd>
        </div>
      </dl>
      <p class="rd-caption beat">{{ s5.traceCaption }}</p>
      <p class="rd-links rv" style="--i: 3">
        <a v-for="l in s5.links" :key="l.href" class="rd-link" :href="l.href">{{ l.text }}</a>
      </p>
    </div>

    <div class="rd-panel-area rv" style="--i: 2">
      <div class="rd-pairchip">
        <ul>
          <li v-for="n in s5.pair" :key="n.name"><strong>{{ n.name }}</strong> <span>{{ n.role }}</span></li>
        </ul>
      </div>
      <p class="rd-caption">{{ s5.pairCaption }}</p>
    </div>

    <div class="rd-wide rd-flow rv" style="--i: 1" data-roadgap>
      <span class="rd-pill">{{ s5.flow.from }}</span>
      <span class="rd-flow-tag">{{ s5.flow.tag }}</span>
      <div class="rd-flow-box">
        <p class="rd-flow-name">{{ s5.flow.box }}</p>
        <p class="rd-flow-bar"><span></span></p>
        <p class="rd-flow-n">{{ s5.backlog }}</p>
        <p class="rd-caption beat">{{ s5.backlogAside }}</p>
      </div>
      <span class="rd-pill">{{ s5.flow.to }}</span>
    </div>
    <p class="rd-sr">{{ s5.sr }}</p>
  </section>
</template>
