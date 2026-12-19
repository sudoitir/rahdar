import { useEffect, useRef } from 'react';

/**
 * Moves focus to the page's h1 when the page arrives. A page that replaces the view because something is missing or
 * failed has no control to start from, so a keyboard or screen-reader user would be left on whatever the address
 * change removed; the heading says where they are. Put it inside the page's `Page`, which holds the heading.
 * `preventScroll`: arriving must never move the page.
 */
export function FocusHeading() {
  const marker = useRef<HTMLSpanElement>(null);
  useEffect(() => {
    const heading = marker.current?.parentElement?.querySelector('h1');
    if (!heading) return;
    heading.setAttribute('tabindex', '-1');
    heading.focus({ preventScroll: true });
  }, []);
  return <span ref={marker} hidden />;
}
