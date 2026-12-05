<script setup lang="ts">
import DefaultTheme from 'vitepress/theme';
import { useData } from 'vitepress';
import { defineAsyncComponent } from 'vue';

// The docs do not pay for the home: its script and styles load as their own chunk.
const RoadHome = defineAsyncComponent(() => import('./home/RoadHome.vue'));

const { frontmatter } = useData();
const DocsLayout = DefaultTheme.Layout;
</script>

<template>
  <RoadHome v-if="frontmatter.layout === 'road'" />
  <DocsLayout v-else />
</template>
