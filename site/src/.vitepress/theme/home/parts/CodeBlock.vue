<script setup lang="ts">
import { onBeforeUnmount, ref } from 'vue';

const props = defineProps<{ lines: readonly string[]; copy: string; copied: string }>();
const done = ref(false);
const pre = ref<HTMLElement | null>(null);
let t: ReturnType<typeof setTimeout> | undefined;

async function doCopy() {
  const text = props.lines.join('\n');
  try {
    await navigator.clipboard.writeText(text);
  } catch {
    const r = document.createRange();
    r.selectNodeContents(pre.value!);
    const s = window.getSelection();
    s?.removeAllRanges();
    s?.addRange(r);
    document.execCommand('copy');
  }
  done.value = true;
  clearTimeout(t);
  t = setTimeout(() => (done.value = false), 1500);
}
onBeforeUnmount(() => clearTimeout(t));
</script>

<template>
  <div class="rd-code">
    <button type="button" class="rd-copybtn" @click="doCopy">
      <span :class="{ 'is-out': done }">{{ copy }}</span>
      <span class="rd-copy-b" :class="{ 'is-in': done }" aria-hidden="true">{{ copied }}</span>
      <span class="rd-sr">{{ done ? copied : '' }}</span>
    </button>
    <pre ref="pre" tabindex="0"><code>{{ lines.join('\n') }}</code></pre>
  </div>
</template>
