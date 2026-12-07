<script setup lang="ts">
// The close of every post: run it, and star it if the post was worth reading (ADR-0253).
// A plain link to the repository; no badge, counter or script from another origin (ADR-0247).
import { computed } from 'vue';
import { useData } from 'vitepress';
import { NAME, REPO } from '../brand.ts';

const COPY = {
  en: {
    title: `Run ${NAME} on your own brokers`,
    body: `${NAME} is open source under Apache-2.0 and starts from one compose file in a few minutes. If this post helped, a star on GitHub helps other operators find it and tells us to keep writing.`,
    star: 'Star on GitHub',
    start: 'Quickstart',
    quickstart: '/guide/quickstart',
  },
  fa: {
    title: `${NAME} را روی بروکرهای خودتان اجرا کنید`,
    body: `${NAME} متن‌باز است (Apache-2.0) و با یک فایل compose در چند دقیقه بالا می‌آید. اگر این نوشته به کارتان آمد، یک ستاره در GitHub کمک می‌کند مهندسان دیگر هم پیدایش کنند، و به ما می‌گوید که ادامه بدهیم.`,
    star: 'ستاره در GitHub',
    start: 'شروع سریع',
    quickstart: '/fa/guide/quickstart',
  },
  'zh-Hans': {
    title: `在你自己的 Broker 上运行 ${NAME}`,
    body: `${NAME} 以 Apache-2.0 协议开源，用一个 compose 文件几分钟就能跑起来。如果这篇文章对你有帮助，欢迎在 GitHub 上点个 Star：它能让更多运维工程师找到这个项目，也让我们知道值得继续写下去。`,
    star: '在 GitHub 上点 Star',
    start: '快速开始',
    quickstart: '/zh/guide/quickstart',
  },
} as const;

const { lang } = useData();
const copy = computed(() => COPY[lang.value as keyof typeof COPY] ?? COPY.en);
</script>

<template>
  <aside class="post-cta" :aria-label="copy.title">
    <p class="post-cta-title">{{ copy.title }}</p>
    <p class="post-cta-body">{{ copy.body }}</p>
    <div class="post-cta-actions">
      <a class="post-cta-star" :href="REPO" rel="noopener">
        <svg aria-hidden="true" viewBox="0 0 16 16" width="16" height="16"><path fill="currentColor" d="M8 .25a.75.75 0 0 1 .67.42l1.88 3.81 4.2.61a.75.75 0 0 1 .42 1.28l-3.04 2.96.72 4.19a.75.75 0 0 1-1.09.79L8 12.33l-3.76 1.98a.75.75 0 0 1-1.09-.79l.72-4.19L.83 6.37a.75.75 0 0 1 .42-1.28l4.2-.61L7.33.67A.75.75 0 0 1 8 .25Z"/></svg>
        {{ copy.star }}
      </a>
      <a class="post-cta-start" :href="copy.quickstart">{{ copy.start }}</a>
    </div>
  </aside>
</template>
