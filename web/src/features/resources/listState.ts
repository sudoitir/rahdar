import { useEffect, useRef, useState } from 'react';
import { useDebouncedCallback } from '@mantine/hooks';

/**
 * A filter field over a filter the address owns: typing writes it once the reader pauses, and a filter that changes
 * under the field, as the back button does, is shown in it instead of being written over.
 */
export function useUrlFilter(applied: string | undefined, write: (filter: string | undefined) => void) {
  const [text, setText] = useState(applied ?? '');
  const own = useRef(applied ?? '');
  const put = (next: string) => {
    own.current = next;
    write(next || undefined);
  };
  const later = useDebouncedCallback(put, 250);
  useEffect(() => {
    const now = applied ?? '';
    if (now === own.current) return;
    own.current = now;
    later.cancel();
    setText(now);
  }, [applied, later]);
  return {
    text,
    type: (next: string) => {
      setText(next);
      later(next);
    },
    // Cancelling first: a write still waiting on the pause would put the old filter back.
    clear: () => {
      later.cancel();
      setText('');
      put('');
    },
  };
}

/** Puts the focus back in a list when the pane beside it goes, so a keyboard goes on from the row it was on. */
export function focusList(label: string): void {
  const grids = [...document.querySelectorAll<HTMLElement>('[role="grid"]')];
  const grid = grids.find((g) => g.getAttribute('aria-label') === label);
  grid?.querySelector<HTMLElement>('[tabindex="0"]')?.focus({ preventScroll: true });
}
