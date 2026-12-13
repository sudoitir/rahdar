import { computed } from 'vue';
import { useData } from 'vitepress';

/**
 * VitePress's own `useLangs` (theme-default/composables/langs), with one change: a page that exists in English only
 * (the reference tree and the API problem types) offers each other language's home, not the same path under that language, which does not
 * exist. Every other page has its counterpart in every language (`scripts/check-locales.ts`). Without this the
 * language menu of every reference page linked a 404 (ADR-0253). `config.ts` aliases the theme's import to this file.
 */
const ENGLISH_ONLY = /^(?:reference|problems)\//;

export function useLangs({ correspondingLink = false } = {}) {
  const { site, localeIndex, page, theme, hash } = useData();
  const currentLang = computed(() => ({
    label: site.value.locales[localeIndex.value]?.label,
    link: site.value.locales[localeIndex.value]?.link || (localeIndex.value === 'root' ? '/' : `/${localeIndex.value}/`),
  }));
  const localeLinks = computed(() =>
    Object.entries(site.value.locales).flatMap(([key, value]) => {
      if (currentLang.value.label === value.label) return [];
      const home = value.link || (key === 'root' ? '/' : `/${key}/`);
      const path = page.value.relativePath.slice(currentLang.value.link.length - 1);
      const follow = theme.value.i18nRouting !== false && correspondingLink && !ENGLISH_ONLY.test(path);
      return { text: value.label, link: normalizeLink(home, follow, path, !site.value.cleanUrls) + (follow ? hash.value : '') };
    }),
  );
  return { localeLinks, currentLang };
}

function normalizeLink(link: string, addPath: boolean, path: string, addExt: boolean): string {
  if (!addPath) return link;
  const tail = path.replace(/(^|\/)index\.md$/, '$1').replace(/\.md$/, addExt ? '.html' : '');
  return link.replace(/\/$/, '') + (tail.startsWith('/') ? tail : '/' + tail);
}
