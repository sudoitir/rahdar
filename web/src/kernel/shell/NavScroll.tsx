import { useCallback, useEffect, useRef, useState, type ComponentProps } from 'react';
import { ScrollArea } from '@mantine/core';
import { useLocation } from '@tanstack/react-router';

import styles from './NavScroll.module.css';

/**
 * Room kept between the open row and the list's edge when it is brought into view: the depth of the fade at that edge
 * (`NavScroll.module.css`) and a little more, so the open row is never drawn faded under it.
 */
const START_MARGIN_REM = 1.75;
const END_MARGIN_REM = 4.25;

/**
 * The sidebar's scrolling list. It says that it scrolls (its edges fade where rows are hidden past them, so the list
 * never seems to end on a lone group heading), and it brings the open row into view on every navigation by moving
 * its own scroll only: never the page's, and never the window's (`rahdar-navigation-and-layout`).
 */
export function NavScroll({ children, className, ...rest }: Readonly<ComponentProps<typeof ScrollArea>>) {
  const viewport = useRef<HTMLDivElement>(null);
  const [edges, setEdges] = useState({ start: false, end: false });
  const place = useLocation({ select: (location) => location.href });

  const measure = useCallback(() => {
    const el = viewport.current;
    if (!el) return;
    const start = el.scrollTop > 1;
    const end = el.scrollTop + el.clientHeight < el.scrollHeight - 1;
    setEdges((previous) => (previous.start === start && previous.end === end ? previous : { start, end }));
  }, []);

  // The open row, brought just inside the list when it is outside it, by the list's own scroll.
  useEffect(() => {
    const el = viewport.current;
    const row = el?.querySelector<HTMLElement>('[aria-current="page"]');
    if (!el || !row) return;
    const rem = Number.parseFloat(getComputedStyle(document.documentElement).fontSize);
    const top = row.getBoundingClientRect().top - el.getBoundingClientRect().top + el.scrollTop;
    const bottom = top + row.offsetHeight;
    // The list's own end has no fade, so a row that sits there is already clear of it.
    const room = el.scrollHeight - el.clientHeight;
    if (top - START_MARGIN_REM * rem < el.scrollTop) el.scrollTop = Math.max(0, top - START_MARGIN_REM * rem);
    else if (bottom + END_MARGIN_REM * rem > el.scrollTop + el.clientHeight && el.scrollTop < room) {
      el.scrollTop = Math.min(room, bottom + END_MARGIN_REM * rem - el.clientHeight);
    }
    measure();
  }, [place, measure]);

  // The fades follow the scroll, and the list's and the window's sizes (a group arriving, a zoom).
  useEffect(() => {
    const el = viewport.current;
    if (!el) return;
    measure();
    const observer = new ResizeObserver(measure);
    observer.observe(el);
    if (el.firstElementChild) observer.observe(el.firstElementChild);
    return () => observer.disconnect();
  }, [measure]);

  return (
    <ScrollArea
      {...rest}
      className={className}
      viewportRef={viewport}
      onScrollPositionChange={measure}
      classNames={{ viewport: styles.viewport }}
      viewportProps={{ 'data-fade-start': edges.start || undefined, 'data-fade-end': edges.end || undefined } as never}
    >
      {children}
    </ScrollArea>
  );
}
