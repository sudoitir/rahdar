<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from 'vue';
import { header } from './content';
import { watchTier } from './motion';
import { provideStory } from './useStory';
import Sky from './chrome/Sky.vue';
import SiteHeader from './chrome/SiteHeader.vue';
import SiteFooter from './chrome/SiteFooter.vue';
import RoadLayer from './road/RoadLayer.vue';
import S1Departure from './scenes/S1Departure.vue';
import S2Written from './scenes/S2Written.vue';
import S3InLine from './scenes/S3InLine.vue';
import S4ClosedGate from './scenes/S4ClosedGate.vue';
import S5NoReply from './scenes/S5NoReply.vue';
import S6Found from './scenes/S6Found.vue';
import S7Hold from './scenes/S7Hold.vue';
import S8Arrival from './scenes/S8Arrival.vue';
import S9Assistant from './scenes/S9Assistant.vue';
import RealScreens from './sections/RealScreens.vue';
import ThreeSystems from './sections/ThreeSystems.vue';
import FourRules from './sections/FourRules.vue';
import ShortListOfNo from './sections/ShortListOfNo.vue';
import AlsoThere from './sections/AlsoThere.vue';
import CloseInstall from './sections/CloseInstall.vue';
import '../styles/home.css';

provideStory();
const root = ref<HTMLElement | null>(null);
const story = ref<HTMLElement | null>(null);
const sentinel = ref<HTMLElement | null>(null);
const scrolled = ref(false);
let stop: (() => void) | undefined;
let reveal: IntersectionObserver | undefined;
let head: IntersectionObserver | undefined;

onMounted(() => {
  stop = watchTier();
  // Scenes and reveals play once, on entry; scroll-linked motion is CSS and needs none of this.
  reveal = new IntersectionObserver(
    (entries) => {
      for (const e of entries) {
        if (!e.isIntersecting) continue;
        const el = e.target as HTMLElement;
        if (el.hasAttribute('data-after')) el.closest('.rd-scene')?.classList.add('is-after');
        else el.classList.add(el.hasAttribute('data-scene') ? 'is-in' : 'in');
      }
    },
    { rootMargin: '0px 0px -22% 0px' },
  );
  root.value?.querySelectorAll('[data-scene], .rv, [data-after]').forEach((el) => reveal!.observe(el));
  head = new IntersectionObserver((entries) => (scrolled.value = !entries[entries.length - 1].isIntersecting));
  if (sentinel.value) head.observe(sentinel.value);
});
onBeforeUnmount(() => {
  stop?.();
  reveal?.disconnect();
  head?.disconnect();
});
</script>

<template>
  <div id="top" ref="root" class="rd">
    <a class="rd-skip" href="#install">{{ header.skip }}</a>
    <span ref="sentinel" class="rd-top-sentinel" aria-hidden="true"></span>
    <Sky />
    <SiteHeader :scrolled="scrolled" />
    <main>
      <div ref="story" class="rd-story">
        <RoadLayer />
        <S1Departure />
        <S2Written />
        <S3InLine />
        <S4ClosedGate />
        <S5NoReply />
        <S6Found />
        <S7Hold />
        <S8Arrival />
      </div>
      <S9Assistant />
      <RealScreens />
      <ThreeSystems />
      <FourRules />
      <ShortListOfNo />
      <AlsoThere />
      <CloseInstall />
    </main>
    <SiteFooter />
  </div>
</template>
