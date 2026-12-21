<script setup lang="ts">
// A page that has a Markdown copy offers it to a reader who pastes into an assistant (ADR-0276). The copy is the
// same-origin file the head names; the blog's policy allows that fetch (connect-src 'self').
import { computed, onBeforeUnmount, ref } from 'vue';
import { useData } from 'vitepress';

const WORDS = {
  root: { copy: 'Copy page', view: 'View as Markdown', copied: 'Copied', failed: 'Could not copy' },
  fa: { copy: 'کپی صفحه', view: 'مشاهده به‌صورت Markdown', copied: 'کپی شد', failed: 'کپی نشد' },
  zh: { copy: '复制页面', view: '查看 Markdown', copied: '已复制', failed: '复制失败' },
} as const;

const { frontmatter, localeIndex } = useData();
const t = computed(() => WORDS[(localeIndex.value as keyof typeof WORDS) ?? 'root'] ?? WORDS.root);
const href = computed(() => {
  const url = frontmatter.value.agentMarkdown;
  // The address is absolute for the head; the control stays on the origin that served the page.
  return typeof url === 'string' ? new URL(url).pathname : '';
});

const status = ref('');
let timer: ReturnType<typeof setTimeout> | undefined;

function say(message: string): void {
  status.value = message;
  clearTimeout(timer);
  timer = setTimeout(() => (status.value = ''), 2000);
}

async function copy(): Promise<void> {
  try {
    const fetched = fetch(href.value).then((r) => {
      if (!r.ok) throw new Error(String(r.status));
      return r.text();
    });
    // Handing the clipboard a promise keeps the write inside the click, which Safari requires.
    if (typeof ClipboardItem !== 'undefined' && navigator.clipboard.write) {
      await navigator.clipboard.write([new ClipboardItem({ 'text/plain': fetched.then((s) => new Blob([s], { type: 'text/plain' })) })]);
    } else {
      await navigator.clipboard.writeText(await fetched);
    }
    say(t.value.copied);
  } catch {
    say(t.value.failed);
  }
}

onBeforeUnmount(() => clearTimeout(timer));
</script>

<template>
  <div v-if="href" class="copy-page">
    <span class="copy-page-status" role="status" aria-live="polite">{{ status }}</span>
    <button type="button" class="copy-page-action" @click="copy">{{ t.copy }}</button>
    <a class="copy-page-action" :href="href" target="_blank" rel="noopener">{{ t.view }}</a>
  </div>
</template>

<style scoped>
.copy-page {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: 4px 12px;
  min-height: 28px;
  margin: 0 0 8px;
  font-size: 13px;
}
/* The status takes the room the buttons leave, so a message never moves them. */
.copy-page-status {
  flex: 1;
  text-align: end;
  color: var(--vp-c-text-2);
}
.copy-page-action {
  padding: 2px 8px;
  border: 1px solid var(--vp-c-divider);
  border-radius: 6px;
  background: transparent;
  color: var(--vp-c-text-2);
  font: inherit;
  line-height: 20px;
  text-decoration: none;
  cursor: pointer;
  transition: color 0.2s, border-color 0.2s;
}
.copy-page-action:hover {
  color: var(--vp-c-brand-1);
  border-color: var(--vp-c-brand-1);
}
.copy-page-action:focus-visible {
  outline: 2px solid var(--vp-c-brand-1);
  outline-offset: 2px;
}
@media (prefers-reduced-motion: reduce) {
  .copy-page-action {
    transition: none;
  }
}
</style>
