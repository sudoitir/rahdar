<script setup lang="ts">
import { ref } from 'vue';
import { screens } from '../content';
import ShotFrame from '../parts/ShotFrame.vue';

const active = ref(0);
const tabs = ref<HTMLElement[]>([]);

function onKey(e: KeyboardEvent, i: number) {
  const n = screens.tabs.length;
  let next = i;
  if (e.key === 'ArrowRight') next = (i + 1) % n;
  else if (e.key === 'ArrowLeft') next = (i - 1 + n) % n;
  else if (e.key === 'Home') next = 0;
  else if (e.key === 'End') next = n - 1;
  else return;
  e.preventDefault();
  active.value = next;
  tabs.value[next]?.focus();
}
</script>

<template>
  <section id="screens" class="rd-section rd-screens" aria-labelledby="sa-h">
    <div class="rd-box">
      <h2 id="sa-h" class="rd-h2s rv">{{ screens.headline }}</h2>
      <div class="rd-tabs" role="tablist" aria-label="Screens">
        <button
          v-for="(t, i) in screens.tabs"
          :id="'tab-' + t.id"
          :key="t.id"
          :ref="(el) => (tabs[i] = el as HTMLElement)"
          type="button"
          role="tab"
          class="rd-tab"
          :aria-selected="active === i"
          :aria-controls="'panel-' + t.id"
          :tabindex="active === i ? 0 : -1"
          @click="active = i"
          @keydown="onKey($event, i)"
        >
          {{ t.label }}
        </button>
      </div>
      <div class="rd-tabstack">
        <div
          v-for="(t, i) in screens.tabs"
          :id="'panel-' + t.id"
          :key="t.id"
          role="tabpanel"
          class="rd-tabpanel"
          :class="{ 'is-active': active === i }"
          :aria-labelledby="'tab-' + t.id"
        >
          <ShotFrame :id="t.id" :alt="t.alt" :dir="t.dir" />
          <p class="rd-caption">{{ t.note }} {{ screens.caption }}</p>
        </div>
      </div>
    </div>
  </section>
</template>
