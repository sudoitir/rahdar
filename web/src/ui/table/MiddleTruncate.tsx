import { useLayoutEffect, useRef, useState, type CSSProperties } from 'react';
import { Tooltip } from '@mantine/core';

import classes from './DataTable.module.css';

/** How much of the end of an identifier always stays visible: its distinguishing suffix. */
const TAIL_CHARS = 12;

/**
 * An identifier shortened in the middle: the start shrinks and the last characters stay, so names that
 * share a prefix (`DLQ.orders.a1b2…`, `DLQ.orders.c3d4…`) stay distinguishable. The full value is the
 * cell's `title` and its reveal panel, and the clipped start stays in the DOM, so it can still be
 * selected and read.
 *
 * The two parts are hidden from assistive technology and from `getByText`, which read the whole value from
 * one visually hidden span instead: read in pieces, the parts come out as two words with a space between.
 *
 * Outside a table, where no cell offers the full value, `tooltip` names it on hover and on keyboard focus:
 * the shortened name takes a tab stop only while it is actually shortened.
 *
 * The ellipsis is the tail's own leading mark, shown only while the start is clipped. `text-overflow`
 * would put it right after the last whole character of the start and leave the rest of the start's box
 * empty between it and the tail: a gap of up to one character. Here the part of a character the start's
 * box ends in is not drawn, and the ellipsis and the tail are drawn that much nearer, so the last whole
 * character, the ellipsis and the tail abut.
 */
export function MiddleTruncate({ text, tooltip = false }: Readonly<{ text: string; tooltip?: boolean }>) {
  const chars = Array.from(text);
  if (chars.length <= TAIL_CHARS) return <>{text}</>;
  return (
    <Shortened
      text={text}
      start={chars.slice(0, -TAIL_CHARS).join('')}
      tail={chars.slice(-TAIL_CHARS).join('')}
      tooltip={tooltip}
    />
  );
}

/** The px of `element`'s box, from its end, that a character without room for the whole of it takes. */
function cutOf(element: HTMLElement): number {
  const text = element.firstChild;
  if (!text) return 0;
  const box = element.getBoundingClientRect().width;
  const range = document.createRange();
  const widthOf = (count: number) => {
    range.setStart(text, 0);
    range.setEnd(text, count);
    return range.getBoundingClientRect().width;
  };
  let [fits, over] = [0, text.textContent?.length ?? 0];
  while (over - fits > 1) {
    const middle = (fits + over) >> 1;
    if (widthOf(middle) <= box) fits = middle;
    else over = middle;
  }
  return Math.max(0, box - widthOf(fits));
}

function Shortened({
  text,
  start,
  tail,
  tooltip,
}: Readonly<{ text: string; start: string; tail: string; tooltip: boolean }>) {
  const startRef = useRef<HTMLSpanElement>(null);
  // What of the start's box is not drawn; null while the whole start fits.
  const [cut, setCut] = useState<number | null>(null);
  const clipped = cut !== null;
  // Before paint, then whenever the start's box changes size: the ellipsis never shows a frame late.
  useLayoutEffect(() => {
    const element = startRef.current;
    if (!element) return;
    const measure = () => setCut(element.scrollWidth > element.clientWidth ? cutOf(element) : null);
    measure();
    const observer = new ResizeObserver(measure);
    observer.observe(element);
    return () => observer.disconnect();
  }, [start]);
  const shown = (
    <span
      className={classes.middle}
      tabIndex={tooltip && clipped ? 0 : undefined}
      style={cut ? ({ '--middle-cut': `${cut}px` } as CSSProperties) : undefined}
    >
      <span
        ref={startRef}
        aria-hidden="true"
        data-clip
        data-clipped={clipped || undefined}
        className={classes.middleStart}
      >
        {start}
      </span>
      <span aria-hidden="true" data-ellipsis={clipped || undefined} className={classes.middleTail}>
        {tail}
      </span>
      <span data-whole className={classes.middleFull}>
        {text}
      </span>
    </span>
  );
  if (!tooltip) return shown;
  return (
    <Tooltip
      label={text}
      disabled={!clipped}
      openDelay={400}
      withArrow
      multiline
      classNames={{ tooltip: classes.tooltip }}
      style={{ overflowWrap: 'anywhere' }}
    >
      {shown}
    </Tooltip>
  );
}
