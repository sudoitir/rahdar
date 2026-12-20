import { useEffect, useRef, type RefObject } from 'react';

/**
 * Runs `onKey` for a key pressed inside `ref`'s element, which is a region and not a control, so it takes no handler of
 * its own. It listens on the document, after the React handlers of the controls inside, so a control that handled the
 * key (a menu closing on Escape) has already marked it `defaultPrevented`. A handler that must keep the key from the
 * listeners after it calls `stopImmediatePropagation`.
 */
export function useKeysWithin(ref: RefObject<HTMLElement | null>, onKey: (event: KeyboardEvent) => void): void {
  const latest = useRef(onKey);
  useEffect(() => {
    latest.current = onKey;
  });
  useEffect(() => {
    const listener = (event: KeyboardEvent) => {
      const region = ref.current;
      if (region && event.target instanceof Node && region.contains(event.target)) latest.current(event);
    };
    document.addEventListener('keydown', listener);
    return () => document.removeEventListener('keydown', listener);
  }, [ref]);
}
