<script setup lang="ts">
// The product's own press and hold (ADR-0186, art direction 3.6): 1500 ms, linear, time-based, kept in every tier.
import { nextTick, onBeforeUnmount, ref } from 'vue';

const props = defineProps<{
  label: string;
  hint: string;
  holding: string;
  released: string;
  done: string;
  readout: (ms: number) => string;
}>();
const emit = defineEmits<{ done: [] }>();

const HOLD = 1500;
const btn = ref<HTMLButtonElement | null>(null);
const fill = ref<HTMLElement | null>(null);
const outcome = ref<HTMLElement | null>(null);
const phase = ref<'idle' | 'holding' | 'done'>('idle');
const live = ref('');
const ms = ref(0);
let anim: Animation | null = null;
let timer: ReturnType<typeof setInterval> | undefined;
let started = 0;

function begin() {
  if (phase.value === 'done' || anim || !fill.value || !btn.value) return;
  const rtl = getComputedStyle(btn.value).direction === 'rtl';
  const from = rtl ? 'inset(0 0 0 100%)' : 'inset(0 100% 0 0)';
  phase.value = 'holding';
  live.value = '';
  started = performance.now();
  ms.value = 0;
  const a = fill.value.animate([{ clipPath: from }, { clipPath: 'inset(0 0 0 0)' }], { duration: HOLD, easing: 'linear', fill: 'forwards' });
  anim = a;
  timer = setInterval(() => (ms.value = Math.min(HOLD, performance.now() - started)), 100);
  a.finished.then(
    () => {
      if (anim === a) complete();
    },
    () => {},
  );
}

function stopTimer() {
  if (timer) clearInterval(timer);
  timer = undefined;
}

function release() {
  if (!anim || phase.value !== 'holding') return;
  const a = anim;
  anim = null;
  stopTimer();
  phase.value = 'idle';
  live.value = props.released;
  // Slow where the reader decides, fast where the system answers: the fill drains in at most 150 ms.
  a.playbackRate = -10;
  a.finished.then(() => a.cancel(), () => {});
}

async function complete() {
  stopTimer();
  anim = null;
  phase.value = 'done';
  live.value = props.done;
  emit('done');
  await nextTick();
  outcome.value?.focus({ preventScroll: true });
}

function onKey(e: KeyboardEvent) {
  if (e.key !== ' ' && e.key !== 'Enter') return;
  e.preventDefault();
  if (!e.repeat) begin();
}
function onKeyUp(e: KeyboardEvent) {
  if (e.key === ' ' || e.key === 'Enter') release();
}
function onDown(e: PointerEvent) {
  if (e.button !== 0) return;
  btn.value?.setPointerCapture(e.pointerId);
  begin();
}
onBeforeUnmount(() => {
  stopTimer();
  anim?.cancel();
});
</script>

<template>
  <div class="rd-hold">
    <button
      ref="btn"
      type="button"
      class="rd-holdbtn"
      :class="{ 'is-holding': phase === 'holding' }"
      :disabled="phase === 'done'"
      aria-describedby="rd-hold-hint"
      @pointerdown="onDown"
      @pointerup="release"
      @pointercancel="release"
      @lostpointercapture="release"
      @keydown="onKey"
      @keyup="onKeyUp"
      @blur="release"
      @contextmenu.prevent
    >
      <span class="rd-hold-label">{{ phase === 'done' ? done : label }}</span>
      <span ref="fill" class="rd-hold-fill" aria-hidden="true">{{ phase === 'done' ? done : label }}</span>
    </button>
    <p id="rd-hold-hint" class="rd-hint">{{ phase === 'holding' ? holding : hint }}</p>
    <p class="rd-readout" aria-hidden="true">{{ readout(ms) }}</p>
    <p ref="outcome" class="rd-outcome" tabindex="-1" role="status" aria-live="polite">{{ live }}</p>
  </div>
</template>
