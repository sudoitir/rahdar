import { useCallback, useEffect, useEffectEvent, useRef, type ReactNode } from 'react';

import classes from './Split.module.css';
import { useShortcuts } from './shortcuts.ts';
import { PaneShown } from './splitPane.ts';

/** Where Escape already means something else: a field, or anything open over the page. */
const OWN_ESCAPE =
  'input, textarea, select, [contenteditable]:not([contenteditable="false"]), [role="dialog"], [role="alertdialog"], [role="menu"], [role="listbox"], [aria-haspopup][aria-expanded="true"]';

/** Escape, wherever the focus is on the page, unless something nearer to the reader takes it. */
function useEscape(active: boolean, onEscape: () => void) {
  const escape = useEffectEvent(onEscape);
  useEffect(() => {
    if (!active) return undefined;
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key !== 'Escape' || event.defaultPrevented || event.isComposing) return;
      if (event.target instanceof Element && event.target.closest(OWN_ESCAPE)) return;
      // A dialog can be open without holding the focus.
      if (document.querySelector('[aria-modal="true"]')) return;
      event.preventDefault();
      escape();
    };
    document.addEventListener('keydown', onKeyDown);
    return () => document.removeEventListener('keydown', onKeyDown);
  }, [active]);
}

/**
 * A list, and beside it what the chosen row holds, told apart by one hairline. Each scrolls on its own; the page does
 * not. With no detail the list has the whole width. In a window too narrow for both, a detail the reader opened covers
 * the list, and one the page opened by itself stays away. Escape closes the pane, and a `DataTable` in the list with an
 * `onFollow` takes the pane along as the reader moves from row to row.
 */
export function Split({
  list,
  detail,
  detailLabel,
  offered = false,
  onClose,
}: Readonly<{
  list: ReactNode;
  /** `null` closes the pane. */
  detail: ReactNode;
  detailLabel: string;
  /** The page opened the detail, not the reader. */
  offered?: boolean;
  /** Closes the pane and gives the focus back to the list (`focusList`). */
  onClose: () => void;
}>) {
  const pane = useRef<HTMLElement>(null);
  const shown = useCallback(() => pane.current !== null && getComputedStyle(pane.current).display !== 'none', []);
  useEscape(Boolean(detail), () => {
    if (shown()) onClose();
  });
  useShortcuts({
    title: 'In a list',
    order: 20,
    shortcuts: detail ? [{ what: 'Close the pane', keys: [['Escape']] }] : [],
  });
  return (
    <div className={classes.split} data-open={detail ? (offered ? 'offered' : 'chosen') : undefined}>
      <div className={classes.list} data-as-pane="">
        <PaneShown value={shown}>{list}</PaneShown>
      </div>
      {detail ? (
        <section ref={pane} aria-label={detailLabel} className={classes.detail}>
          {detail}
        </section>
      ) : null}
    </div>
  );
}
