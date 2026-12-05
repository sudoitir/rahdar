<script setup lang="ts">
import { onMounted, ref } from 'vue';
import { useData } from 'vitepress';
import { header, NAME } from '../content';
import { tier } from '../motion';

defineProps<{ scrolled: boolean }>();
const { isDark } = useData();
// The scheme is applied before hydration; the label names the scheme a click switches to (CSS picks the word, the name follows after mount).
const mounted = ref(false);
onMounted(() => (mounted.value = true));

function toggle() {
  isDark.value = !isDark.value;
}
function jump(e: Event) {
  e.preventDefault();
  const el = document.getElementById('install');
  el?.scrollIntoView({ behavior: tier.value === 'still' ? 'auto' : 'smooth', block: 'start' });
  el?.focus({ preventScroll: true });
}
</script>

<template>
  <header class="rd-header" :class="{ 'is-scrolled': scrolled }">
    <div class="rd-header-in">
      <a class="rd-lockup" href="/" target="_self" :aria-label="NAME">
        <img class="rd-logo-light" src="/brand/rahdar-horizontal-light.svg" :alt="NAME" width="1248" height="256" />
        <img class="rd-logo-dark" src="/brand/rahdar-horizontal-dark.svg" :alt="NAME" width="1248" height="256" />
      </a>
      <nav class="rd-nav" aria-label="Main">
        <a v-for="l in header.links" :key="l.href" :href="l.href" :class="{ 'rd-nav-extra': l.text !== 'Guide' }">{{ l.text }}</a>
        <button type="button" class="rd-themebtn" :aria-label="mounted ? (isDark ? 'Switch to light scheme' : 'Switch to dark scheme') : undefined" @click="toggle">
          <span class="rd-tl">Light</span><span class="rd-td">Dark</span>
        </button>
        <a class="rd-btn rd-btn-sm" href="#install" @click="jump">{{ header.install }}</a>
      </nav>
    </div>
  </header>
</template>
