<script setup lang="ts">
import { computed } from 'vue';
import { useData } from 'vitepress';
import { useUpgradeTarget } from './useUpgradeTarget';

/** `summary`: the upgrade and the releases it skips. `compose`, `ha`: the commands, with the version filled in. */
const props = defineProps<{ show: 'summary' | 'compose' | 'ha' }>();
const { localeIndex } = useData();
const { from, target, skipped } = useUpgradeTarget();

const WORDS = {
  root: {
    to: 'Upgrading to',
    from: 'from',
    none: 'The newest release could not be read; use the version from the release notes.',
    skipped: 'Releases this upgrade includes. Read the notes of each:',
    breaking: 'Breaking',
    wait: '# wait until rahdar-1 is ready (GET /readyz answers 200), then',
  },
  fa: {
    to: 'به‌روزرسانی به',
    from: 'از',
    none: 'جدیدترین نسخه خوانده نشد؛ نسخه را از یادداشت‌های انتشار بردارید.',
    skipped: 'نسخه‌هایی که این به‌روزرسانی در بر دارد. یادداشت هر کدام را بخوانید:',
    breaking: 'ناسازگار',
    wait: '# صبر کنید تا rahdar-1 آماده شود (GET /readyz پاسخ 200 بدهد)، سپس',
  },
  zh: {
    to: '升级到',
    from: '起始版本',
    none: '无法读取最新版本，请使用发布说明中的版本号。',
    skipped: '本次升级包含以下版本，请逐一阅读其说明：',
    breaking: '不兼容',
    wait: '# 等待 rahdar-1 就绪（GET /readyz 返回 200）后再执行',
  },
} as const;
const t = computed(() => WORDS[(localeIndex.value as keyof typeof WORDS) ?? 'root'] ?? WORDS.root);
const version = computed(() => target.value ?? 'YYYY.MM.N');

const code = computed(() => {
  const v = version.value;
  if (props.show === 'compose')
    return [
      '# .env',
      `RAHDAR_IMAGE=sudoit1/rahdar:${v}`,
      '',
      'docker compose -f deploy/compose/compose.prod.yaml --env-file .env pull rahdar',
      'docker compose -f deploy/compose/compose.prod.yaml --env-file .env up -d rahdar',
    ].join('\n');
  return [
    '# .env',
    `RAHDAR_IMAGE=sudoit1/rahdar:${v}`,
    '',
    'docker compose -f deploy/compose/compose.ha.yaml --env-file .env pull rahdar-1 rahdar-2',
    'docker compose -f deploy/compose/compose.ha.yaml --env-file .env up -d --no-deps rahdar-1',
    t.value.wait,
    'docker compose -f deploy/compose/compose.ha.yaml --env-file .env up -d --no-deps rahdar-2',
  ].join('\n');
});
</script>

<template>
  <div v-if="show === 'summary'" class="upgrade-summary custom-block tip">
    <p v-if="target" class="upgrade-line">
      {{ t.to }} <strong dir="ltr">{{ target }}</strong
      ><template v-if="from"> {{ t.from }} <strong dir="ltr">{{ from }}</strong></template>
    </p>
    <p v-else>{{ t.none }}</p>
    <template v-if="skipped.length">
      <p>{{ t.skipped }}</p>
      <ul>
        <li v-for="r in skipped" :key="r.version">
          <a :href="r.url" target="_blank" rel="noopener noreferrer" dir="ltr">{{ r.version }}</a>
          <span v-if="r.breaking" class="upgrade-breaking">{{ t.breaking }}</span>
        </li>
      </ul>
    </template>
  </div>
  <div v-else class="language-bash vp-adaptive-theme" dir="ltr">
    <button title="Copy Code" class="copy"></button><span class="lang">bash</span>
    <pre class="vp-code"><code>{{ code }}</code></pre>
  </div>
</template>

<style scoped>
.upgrade-line {
  font-size: 1.05em;
}
.upgrade-breaking {
  margin-inline-start: 0.5em;
  padding: 0 0.4em;
  border: 1px solid var(--vp-c-warning-1);
  border-radius: 4px;
  color: var(--vp-c-warning-1);
  font-size: 0.85em;
  font-weight: 600;
}
</style>
