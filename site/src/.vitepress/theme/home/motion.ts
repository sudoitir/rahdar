// Motion tiers (art direction 3.2): chosen once, before the first frame, by a head script that sets
// html[data-motion]. This module re-reads it live and exposes it to components.
import { ref } from 'vue';

export type Tier = 'timeline' | 'io' | 'still';

export function detectTier(): Tier {
  if (matchMedia('(prefers-reduced-motion: reduce)').matches) return 'still';
  return CSS.supports('animation-timeline: view()') ? 'timeline' : 'io';
}

/** SSR and a no-JS page render the still tier; it is also what the page is before it mounts. */
export const tier = ref<Tier>('still');

/** Applies the tier to <html> and follows the reader's setting live. Returns the cleanup. */
export function watchTier(): () => void {
  const mql = matchMedia('(prefers-reduced-motion: reduce)');
  const apply = () => {
    const t = detectTier();
    document.documentElement.dataset.motion = t;
    tier.value = t;
  };
  apply();
  mql.addEventListener('change', apply);
  return () => mql.removeEventListener('change', apply);
}

export const reducedOrNot = () => tier.value === 'still';
