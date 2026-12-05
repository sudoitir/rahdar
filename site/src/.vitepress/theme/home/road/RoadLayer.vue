<script setup lang="ts">
// The road: one path through the lanes of scenes 1 to 8, drawn as negative space (a channel cut through
// two walls), measured from the page itself so it stitches at any width. The dot rides it.
import { nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { tier } from '../motion';
import { useStory } from '../useStory';

const story = useStory();
const wrap = ref<HTMLElement | null>(null);
const dot = ref<HTMLElement | null>(null);
const reply = ref<HTMLElement | null>(null);
const pathEl = ref<SVGPathElement | null>(null);

const size = ref({ w: 0, h: 0 });
const d = ref('');
const returnD = ref('');
const idleD = ref('');
const idleClipY = ref(0);
const stopPos = ref<{ id: string; x: number; y: number }[]>([]);
const bands = ref<{ y: number; h: number; tone: number }[]>([]);
const gap = ref<{ y: number; h: number } | null>(null);
const stopL: Record<string, number> = {};
const stopY: Record<string, number> = {};
let hostTop = 0;
let anim: Animation | null = null;
let fade: Animation | null = null;
let ro: ResizeObserver | null = null;
let io: IntersectionObserver | null = null;
let hostEl: HTMLElement | null = null;
let ioIndex = 0;
let relight: number | undefined;

const ORDER = ['1', '2', '3', '4', '5', '6', '7', '8'];

function roadWidth(): number {
  return parseFloat(getComputedStyle(wrap.value!).getPropertyValue('--road')) || 28;
}

function lengthAtY(path: SVGPathElement, y: number): number {
  let lo = 0;
  let hi = path.getTotalLength();
  for (let i = 0; i < 24; i++) {
    const mid = (lo + hi) / 2;
    if (path.getPointAtLength(mid).y < y) lo = mid;
    else hi = mid;
  }
  return lo;
}

async function measure() {
  const host = hostEl!;
  const hb = host.getBoundingClientRect();
  hostTop = hb.top + window.scrollY;
  const scenes = [...host.querySelectorAll<HTMLElement>('[data-scene]')];
  const rows = scenes.map((s) => {
    const r = s.getBoundingClientRect();
    const lane = s.querySelector<HTMLElement>('[data-lane]');
    const lr = lane?.getBoundingClientRect();
    return { top: r.top - hb.top, bottom: r.bottom - hb.top, x: lr && lr.width + lr.height > 0 ? lr.left - hb.left + lr.width / 2 : -1 };
  });
  rows.forEach((row, i) => {
    if (row.x < 0) row.x = i > 0 ? rows[i - 1].x : hb.width / 2;
  });
  const ys: Record<string, number> = {};
  host.querySelectorAll<HTMLElement>('[data-stop]').forEach((e) => {
    const r = e.getBoundingClientRect();
    // A stop that is not rendered at this width (a strip that exists only on a wide screen) has no box.
    if (!r.width && !r.height) return;
    ys[e.dataset.stop!] = r.top - hb.top + r.height / 2;
  });
  const fork = host.querySelector<HTMLElement>('[data-fork]')?.getBoundingClientRect();
  // Where a wide row crosses the road (the flow strip), the walls stop above it and start again below.
  const cross = host.querySelector<HTMLElement>('[data-roadgap]')?.getBoundingClientRect();
  gap.value = cross && cross.width ? { y: cross.top - hb.top - 32, h: cross.height + 64 } : null;
  if (!rows.length || ys['1'] === undefined || ys['8'] === undefined) return;
  Object.assign(stopY, ys);
  // The still page paints one tone per scene; the road is drawn above these bands, not under a scene background.
  bands.value = rows.map((r, i) => ({ y: r.top, h: r.bottom - r.top, tone: i >= 3 && i <= 6 ? 1 : i === 7 ? 2 : 0 }));
  let p = 'M' + rows[0].x + ' ' + ys['1'];
  for (let i = 0; i < rows.length - 1; i++) {
    const a = rows[i];
    const b = rows[i + 1];
    if (Math.abs(a.x - b.x) > 0.5) {
      // The hero's road bends once, inside the first screen, from lane H to the story's lane.
      const yb = i === 0 ? a.top + (a.bottom - a.top) * 0.62 : a.bottom;
      const hgt = i === 0 ? Math.min(300, Math.max(130, a.bottom - yb + 120)) : Math.min(300, Math.max(130, Math.abs(a.x - b.x) * 0.85));
      p += ' L' + a.x + ' ' + yb + ' C' + a.x + ' ' + (yb + hgt / 2) + ' ' + b.x + ' ' + (yb + hgt / 2) + ' ' + b.x + ' ' + (yb + hgt);
    }
  }
  p += ' L' + rows[rows.length - 1].x + ' ' + ys['8'];
  size.value = { w: hb.width, h: hb.height };
  d.value = p;
  const x5 = rows[4]?.x ?? hb.width / 2;
  const xr = x5 + roadWidth();
  returnD.value = fork && ys['7b'] !== undefined ? 'M' + xr + ' ' + (fork.top - hb.top + fork.height / 2) + ' V' + ys['7b'] : '';
  idleD.value = p;
  idleClipY.value = ys['7'] ?? 0;
  await nextTick();
  const path = pathEl.value!;
  const stops: { id: string; x: number; y: number }[] = [];
  for (const id of Object.keys(ys)) {
    const L = lengthAtY(path, ys[id]);
    stopL[id] = L;
    const pt = path.getPointAtLength(L);
    stops.push({ id, x: pt.x, y: ys[id] });
  }
  stopPos.value = stops;
  dot.value!.style.setProperty('offset-path', "path('" + p + "')");
  if (reply.value && returnD.value) reply.value.style.setProperty('offset-path', "path('" + returnD.value + "')");
  place();
}

function supportsTimeline(): boolean {
  return typeof (window as unknown as { ScrollTimeline?: unknown }).ScrollTimeline === 'function';
}

function ids(): string[] {
  return story.held ? ORDER.flatMap((i) => (i === '7' ? ['7b'] : [i])) : ORDER.filter((i) => Number(i) <= 7);
}

/** Builds the scroll-linked animation: the dot holds still across a range of scroll at each stop. */
function buildScrollDot() {
  anim?.cancel();
  anim = null;
  fade?.cancel();
  fade = null;
  const el = dot.value;
  if (!el || tier.value !== 'timeline' || !supportsTimeline() || stopL['1'] === undefined) return;
  const vh = window.innerHeight;
  const maxS = Math.max(1, document.documentElement.scrollHeight - vh);
  const list = ids();
  const frames: Keyframe[] = [];
  const A: Record<string, number> = {};
  const B: Record<string, number> = {};
  let prevB = -1;
  list.forEach((id, i) => {
    const L = stopL[id];
    if (L === undefined) return;
    const yKey = id === '7b' ? stopY['7'] : stopY[id];
    let a = id === '1' ? 0 : hostTop + yKey - 0.6 * vh;
    a = Math.max(a, prevB + 1);
    const hold = id === '1' ? 0.1 * vh : id === '8' ? 0.2 * vh : 0.45 * vh;
    let b = i === list.length - 1 && !story.held ? maxS : a + hold;
    if (i === list.length - 1) b = maxS;
    prevB = b;
    A[id] = a;
    B[id] = b;
    frames.push({ offset: Math.min(1, a / maxS), offsetDistance: L + 'px' });
    frames.push({ offset: Math.min(1, Math.max(b, a) / maxS), offsetDistance: L + 'px' });
  });
  if (frames.length < 2) return;
  const tl = new (window as unknown as { ScrollTimeline: new (o: object) => AnimationTimeline }).ScrollTimeline({
    source: document.scrollingElement,
    axis: 'block',
  });
  anim = el.animate(frames, { timeline: tl, fill: 'both', easing: 'linear', duration: 1 } as KeyframeAnimationOptions);
  // The dot is out of sight while the dimmed layer of scene 6 is up and relit on its result row, never over its text.
  const seven = story.held ? '7b' : '7';
  const ops: Keyframe[] = [];
  const push = (off: number, opacity: number) => {
    const last = ops.length ? (ops[ops.length - 1].offset as number) : 0;
    ops.push({ offset: Math.min(1, Math.max(last, off / maxS)), opacity });
  };
  if (B['5'] !== undefined && A['6'] !== undefined && B['6'] !== undefined && A[seven] !== undefined) {
    const eps = 0.08 * vh;
    push(0, 1);
    push(B['5'], 1);
    push(Math.min(B['5'] + eps, A['6']), 0);
    push(A['6'], 0);
    push(A['6'] + 0.2 * vh, 1);
    push(Math.max(B['6'], A['6'] + 0.2 * vh), 1);
    push(B['6'] + eps, 0);
    push(A[seven], 0);
    push(A[seven] + 0.1 * vh, 1);
    push(maxS, 1);
    fade = el.animate(ops, { timeline: tl, fill: 'both', easing: 'linear', duration: 1 } as KeyframeAnimationOptions);
  }
}

/** The io tier: the same rule, with one timer for the relight. */
function ioVisibility() {
  const el = dot.value;
  if (!el) return;
  window.clearTimeout(relight);
  if (ioIndex === 5) {
    el.style.opacity = '0';
    relight = window.setTimeout(() => dot.value && (dot.value.style.opacity = ''), 2900);
  } else el.style.opacity = '';
}

function place() {
  const el = dot.value;
  if (!el) return;
  if (tier.value === 'timeline') {
    buildScrollDot();
  } else if (tier.value === 'io') {
    anim?.cancel();
    fade?.cancel();
    ioVisibility();
    const id = ids()[Math.min(ioIndex, ids().length - 1)];
    el.style.offsetDistance = (stopL[id] ?? 0) + 'px';
  } else {
    anim?.cancel();
    fade?.cancel();
  }
}

function watchScenes() {
  io?.disconnect();
  io = new IntersectionObserver(
    (entries) => {
      for (const e of entries) {
        if (!e.isIntersecting) continue;
        const idx = Number((e.target as HTMLElement).dataset.scene) - 1;
        if (idx > ioIndex) ioIndex = idx;
      }
      place();
    },
    { rootMargin: '0px 0px -45% 0px' },
  );
  hostEl!.querySelectorAll('[data-scene]').forEach((s) => io!.observe(s));
}

watch(
  () => story.held,
  async (held) => {
    if (!held) return;
    const el = dot.value;
    place();
    if (tier.value === 'still' || !el) return;
    const ease = 'cubic-bezier(0.77, 0, 0.175, 1)';
    if (tier.value === 'timeline' && stopL['7'] !== undefined && stopL['7b'] !== undefined) {
      const hop = el.animate([{ offsetDistance: stopL['7'] + 'px' }, { offsetDistance: stopL['7b'] + 'px' }], { duration: 600, easing: ease, fill: 'forwards' });
      hop.finished.then(() => hop.cancel()).catch(() => {});
    }
    if (reply.value && returnD.value) {
      const r = reply.value;
      const len = Math.abs((stopY['7b'] ?? 0) - (stopY['5'] ?? 0));
      r.animate([{ opacity: 1, offsetDistance: '0px' }, { opacity: 1, offsetDistance: len + 'px' }], { duration: 600, delay: 600, easing: ease, fill: 'both' });
    }
  },
);
watch(tier, () => {
  void measure();
});

onMounted(() => {
  hostEl = wrap.value!.parentElement;
  if (!hostEl) return;
  void measure();
  ro = new ResizeObserver(() => void measure());
  ro.observe(hostEl);
  void document.fonts?.ready.then(() => measure());
  watchScenes();
});
onBeforeUnmount(() => {
  ro?.disconnect();
  io?.disconnect();
  anim?.cancel();
  fade?.cancel();
  window.clearTimeout(relight);
});
</script>

<template>
  <div ref="wrap" class="rd-roadlayer" aria-hidden="true">
    <svg v-if="size.w" class="rd-road" :width="size.w" :height="size.h" :viewBox="'0 0 ' + size.w + ' ' + size.h">
      <defs>
        <mask id="rd-cut" maskUnits="userSpaceOnUse" x="0" y="0" :width="size.w" :height="size.h">
          <rect :width="size.w" :height="size.h" fill="#fff" />
          <path :d="d" class="rd-cut" fill="none" />
          <path v-if="returnD" :d="returnD" class="rd-cut rd-cut-return" fill="none" />
          <rect v-if="gap" x="0" :y="gap.y" :width="size.w" :height="gap.h" fill="#000" />
        </mask>
        <clipPath id="rd-idle-clip"><rect x="0" :y="idleClipY" :width="size.w" :height="size.h" /></clipPath>
      </defs>
      <template v-if="tier === 'still'">
        <rect v-for="(b, i) in bands.filter((x) => x.tone)" :key="i" x="0" :y="b.y" :width="size.w" :height="b.h" :class="'rd-band rd-band-' + b.tone" />
      </template>
      <path ref="pathEl" :d="d" class="rd-walls" fill="none" mask="url(#rd-cut)" />
      <path v-if="story.skipped && !story.held" :d="idleD" class="rd-idle" fill="none" clip-path="url(#rd-idle-clip)" />
      <template v-if="tier === 'still'">
        <circle
          v-for="s in stopPos.filter((p) => (story.held ? p.id !== '7' : p.id !== '7b' && p.id !== '8'))"
          :key="s.id"
          :cx="s.x"
          :cy="s.y"
          r="6"
          class="rd-stopdot"
        />
        <circle v-if="story.held && stopPos.length" :cx="(stopPos.find((p) => p.id === '7b') ?? stopPos[0]).x + 50" :cy="stopY['5'] ?? 0" r="4" class="rd-stopdot rd-stopdot-reply" />
      </template>
    </svg>
    <div v-show="tier !== 'still'" ref="dot" class="rd-dot"></div>
    <div ref="reply" class="rd-dot rd-dot-reply"></div>
  </div>
</template>
