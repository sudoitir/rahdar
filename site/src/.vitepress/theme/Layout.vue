<script setup lang="ts">
import DefaultTheme from 'vitepress/theme';
import { useData } from 'vitepress';
import { defineAsyncComponent } from 'vue';
import CopyPage from './CopyPage.vue';
import PostCta from './PostCta.vue';

// The docs do not pay for the home: its script and styles load as their own chunk.
const ProductHome = defineAsyncComponent(() => import('./home/Home.vue'));

const { frontmatter } = useData();

// A blog post states its date and author above its title; the author wrote them in the frontmatter.
const posted = (): string => {
  const d = frontmatter.value.date;
  return d ? new Date(d).toISOString().slice(0, 10) : '';
};
const DocsLayout = DefaultTheme.Layout;
</script>

<template>
  <ProductHome v-if="frontmatter.layout === 'product'" />
  <DocsLayout v-else>
    <template #doc-before>
      <CopyPage />
      <p v-if="frontmatter.date && frontmatter.author" class="blog-byline">
        <time :datetime="posted()">{{ posted() }}</time>
        <span>{{ frontmatter.author }}</span>
      </p>
    </template>
    <template #doc-after>
      <PostCta v-if="frontmatter.pageClass === 'blog-post'" />
    </template>
  </DocsLayout>
</template>
