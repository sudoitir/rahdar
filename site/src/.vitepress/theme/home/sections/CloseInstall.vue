<script setup lang="ts">
import { close, NAME } from '../content';
import { QUICKSTART, TRY } from '../quickstart';
import { SYMBOL_BLOCKS } from '../road';
import { useStory } from '../useStory';
import CodeBlock from '../parts/CodeBlock.vue';

const story = useStory();

function again(e: Event) {
  e.preventDefault();
  window.scrollTo({ top: 0, behavior: matchMedia('(prefers-reduced-motion: reduce)').matches ? 'auto' : 'smooth' });
}
function goBack(e: Event) {
  e.preventDefault();
  const b = document.querySelector<HTMLButtonElement>('.rd-holdbtn');
  b?.scrollIntoView({ block: 'center' });
  b?.focus({ preventScroll: true });
}
</script>

<template>
  <section id="install" class="rd-section rd-close" tabindex="-1" aria-labelledby="close-h">
    <div class="rd-box rd-close-in">
      <svg class="rd-symbol" viewBox="0 0 240 240" role="img" :aria-label="NAME">
        <path v-for="(b, i) in SYMBOL_BLOCKS" :key="i" :d="b" :class="'rd-sym-' + i" />
      </svg>
      <h2 id="close-h" class="rd-h2s rv">{{ close.headline }}</h2>
      <p class="rd-lead rv" style="--i: 1">{{ close.tryLead }}</p>
      <CodeBlock :lines="[TRY]" :copy="close.copy" :copied="close.copied" />
      <p class="rd-caption">{{ close.tryNeeds }}</p>
      <p class="rd-lead">{{ close.lead }}</p>
      <p class="rd-trust"><a :href="close.trust.href">{{ close.trust.text }}</a></p>
      <CodeBlock :lines="QUICKSTART" :copy="close.copy" :copied="close.copied" />
      <p class="rd-body">{{ close.after }}</p>
      <p class="rd-caption">{{ close.size }}</p>
      <div class="rd-actions">
        <a class="rd-btn" href="https://github.com/sudoitir/rahdar">{{ close.star }}</a>
        <a class="rd-textlink" :href="close.quickstart.href">{{ close.quickstart.text }}</a>
        <a class="rd-textlink" href="#top" @click="again">{{ close.again }}</a>
      </div>
      <p v-if="story.skipped && !story.held" class="rd-skipped">
        {{ close.skipped }} <a href="#" @click="goBack">{{ close.skippedLink }}</a>
      </p>
    </div>
  </section>
</template>
