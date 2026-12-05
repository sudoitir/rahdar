<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue';
import { s8 } from '../content';
import { threads } from '../road';
import { useStory } from '../useStory';
import ShotFrame from '../parts/ShotFrame.vue';

const story = useStory();
const lines = threads();
// The capture is fetched as soon as scene 7 is near, so the mat never waits for it when scene 8 arrives.
const near = ref(false);
let watcher: IntersectionObserver | undefined;
onMounted(() => {
  const s7 = document.querySelector('[data-scene="7"]');
  if (!s7 || !('IntersectionObserver' in window)) {
    near.value = true;
    return;
  }
  watcher = new IntersectionObserver(
    (entries) => {
      if (entries.some((e) => e.isIntersecting)) {
        near.value = true;
        watcher?.disconnect();
      }
    },
    { rootMargin: '100% 0px' },
  );
  watcher.observe(s7);
});
onBeforeUnmount(() => watcher?.disconnect());
const pill = computed(() => (story.held ? s8.pillAfter : story.skipped ? s8.pillSkipped : s8.pillBefore));
</script>

<template>
  <section class="rd-scene rd-s8" data-scene="8" aria-labelledby="s8-h">
    <div class="rd-s8-track">
      <div class="rd-s8-pin">
        <div class="rd-lane" data-lane>
          <span class="rd-pill rd-pill-warehouse" data-stopwrap><i class="rd-seat" data-stop="8"></i>{{ s8.pill }}</span>
          <p class="rd-arrival" :class="{ 'is-quiet': !story.held && !story.skipped }">{{ pill }}</p>
        </div>

        <div class="rd-threads" aria-hidden="true">
          <svg viewBox="0 0 1000 600" preserveAspectRatio="xMidYMid slice">
            <path v-for="(t, i) in lines" :key="i" :d="t.d" :class="t.ours ? 'is-ours' : ''" fill="none" />
          </svg>
        </div>

        <div class="rd-s8-body">
          <p class="rd-arrival rd-arrival-m" :class="{ 'is-quiet': !story.held && !story.skipped }">
            <span v-for="t in [s8.pillBefore, s8.pillSkipped, s8.pillAfter]" :key="t" :class="{ on: t === pill }">{{ t }}</span>
          </p>
          <h2 id="s8-h" class="rd-h2 rv" style="--i: 0">{{ s8.headline }}</h2>
          <div class="rd-s8-shot">
            <ShotFrame :id="s8.shot.id" :alt="s8.shot.alt" :dir="s8.shot.dir" :eager="near">
              <template #overlay>
                <span v-for="k in s8.callouts" :key="k.n" class="rd-callout" :style="{ insetInlineStart: k.x + '%', insetBlockStart: k.y + '%', '--n': k.n }">{{ k.n }}</span>
              </template>
            </ShotFrame>
          </div>
        </div>
      </div>
    </div>
    <div class="rd-s8-after">
      <ol class="rd-callouts">
        <li v-for="k in s8.callouts" :key="k.n"><b>{{ k.n }}</b> {{ k.text }}</li>
      </ol>
      <p class="rd-body">{{ s8.body }}</p>
      <a class="rd-link" :href="s8.link.href">{{ s8.link.text }}</a>
    </div>
  </section>
</template>
