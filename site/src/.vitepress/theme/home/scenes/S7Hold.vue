<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from 'vue';
import { s7 } from '../content';
import { useStory } from '../useStory';
import HoldButton from '../parts/HoldButton.vue';
import QueueDots from '../road/QueueDots.vue';

const story = useStory();
const sentinel = ref<HTMLElement | null>(null);
let io: IntersectionObserver | null = null;
let ioNext: IntersectionObserver | null = null;

function onDone() {
  story.held = true;
  story.skipped = false;
}
function goBack(e: Event) {
  e.preventDefault();
  document.querySelector<HTMLButtonElement>('.rd-holdbtn')?.scrollIntoView({ block: 'center' });
  document.querySelector<HTMLButtonElement>('.rd-holdbtn')?.focus({ preventScroll: true });
}

onMounted(() => {
  io = new IntersectionObserver((entries) => {
    const e = entries[entries.length - 1];
    if (!e.isIntersecting && e.boundingClientRect.top < 0 && !story.held) story.skipped = true;
  });
  if (sentinel.value) io.observe(sentinel.value);
  // A jump (an anchor, the End key) can carry the reader past the sentinel without it ever being seen, so the
  // arrival scene counts too: once its top is above the viewport the reader has gone by.
  ioNext = new IntersectionObserver((entries) => {
    const e = entries[entries.length - 1];
    if (e.boundingClientRect.top < 0 && !story.held) story.skipped = true;
  });
  const next = document.querySelector('.rd-s8');
  if (next) ioNext.observe(next);
});
onBeforeUnmount(() => {
  io?.disconnect();
  ioNext?.disconnect();
});
</script>

<template>
  <section class="rd-scene rd-s7" data-scene="7" aria-labelledby="s7-h" :class="{ 'is-held': story.held }">
    <div class="rd-lane" data-lane>
      <span class="rd-qstop" data-stop="7"></span>
      <QueueDots :count="8" class="rd-column" />
      <span class="rd-pill rd-pill-quote" data-stop="7b">{{ s7.pill }}</span>
    </div>

    <div class="rd-copy">
      <h2 id="s7-h" class="rd-h2 rv" style="--i: 0">{{ s7.headline }}</h2>
      <p class="rd-body rv" style="--i: 1">{{ s7.body }}</p>
      <div class="rd-slot">
        <p v-if="story.skipped && !story.held" class="rd-skipped">
          {{ s7.skipped }} <a href="#" @click="goBack">{{ s7.goBack }}</a>
        </p>
        <p v-if="story.held" class="rd-answered beat">{{ s7.answered }}</p>
      </div>
    </div>

    <div class="rd-panel-area rv" style="--i: 2">
      <div class="rd-panel rd-confirm">
        <div class="rd-field">
          <label for="s7-sel">{{ s7.selectorLabel }}</label>
          <input id="s7-sel" type="text" readonly :value="s7.selector" />
        </div>
        <dl class="rd-preview">
          <dt>{{ s7.previewTitle }}</dt>
          <dd v-for="(r, i) in s7.preview" :key="i">
            <strong v-if="i === 0">{{ r[0] }}</strong
            ><template v-else>{{ r[0] }}</template
            ><template v-if="r[1]">{{ ' ' + r[1] }}</template>
          </dd>
        </dl>
        <p class="rd-caption">{{ s7.footnote }}</p>
        <HoldButton
          :label="s7.hold"
          :hint="s7.hint"
          :holding="s7.holding"
          :released="s7.released"
          :done="s7.done"
          :readout="s7.readout"
          @done="onDone"
        />
      </div>
    </div>

    <div class="rd-wide rd-audit rv" style="--i: 1" tabindex="0" role="region" aria-label="Audit">
      <table class="rd-table rd-audit-table">
        <caption class="rd-sr">Audit</caption>
        <thead>
          <tr><th v-for="h in s7.audit.cols" :key="h" scope="col">{{ h }}</th></tr>
        </thead>
        <tbody>
          <tr v-if="!story.held && !story.skipped" class="rd-empty-row">
            <td :colspan="s7.audit.cols.length">{{ s7.audit.empty }}</td>
          </tr>
          <template v-if="story.held || story.skipped">
            <tr class="is-mine rd-audit-row" style="--i: 0">
              <td v-for="(v, j) in s7.audit.rows[0]" :key="j">{{ v }}</td>
            </tr>
          </template>
          <template v-if="story.held">
            <tr class="is-mine rd-audit-row" style="--i: 1">
              <td v-for="(v, j) in s7.audit.rows[1]" :key="j">{{ v }}</td>
            </tr>
            <tr class="is-outside rd-audit-row" style="--i: 2">
              <td v-for="(v, j) in s7.audit.outside" :key="j">{{ v }}</td>
            </tr>
          </template>
        </tbody>
      </table>
      <p class="rd-caption">{{ s7.audit.caption }}</p>
    </div>
    <span ref="sentinel" class="rd-sentinel"></span>
    <p class="rd-sr">{{ s7.sr }}</p>
  </section>
</template>
