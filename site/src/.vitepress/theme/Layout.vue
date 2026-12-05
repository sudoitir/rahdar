<script setup lang="ts">
import DefaultTheme from 'vitepress/theme';
import { useData } from 'vitepress';
import RoadHome from './home/RoadHome.vue';

const { frontmatter } = useData();
const DocsLayout = DefaultTheme.Layout;
</script>

<template>
  <RoadHome v-if="frontmatter.layout === 'road'" />
  <DocsLayout v-else />
</template>
