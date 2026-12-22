import { useLayoutEffect, useState, type RefObject } from 'react';

/** What can stand above a table: a row of controls, a section's heading or the page's title. */
export type ControlsPlace = 'row' | 'heading' | 'title';

export interface ControlsHost {
  place: ControlsPlace;
  element: HTMLElement;
}

/** Boxes a table's controls never leave: they are about what is inside the box. */
const BOUNDARY =
  'main, [role="dialog"], [data-section-panel], [data-as-pane], [data-variant="card"], .mantine-Paper-root, .mantine-Card-root';

/** Elements that take no room, so what is under them is still right under what is before them. */
const UNSEEN = 'style, script, [hidden], [style*="display: none"], .mantine-VisuallyHidden-root';

/** A drawing of the table's own rows, such as a histogram: the two are one thing, and the controls stand above both. */
const SAME_ROWS = '[data-as-drawn-rows]';

function seenBefore(element: Element): Element | null {
  let previous = element.previousElementSibling;
  while (previous?.matches(`${UNSEEN}, ${SAME_ROWS}`)) previous = previous.previousElementSibling;
  return previous;
}

/** The row, heading or title `frame` begins right under, with nothing between them; null when something is. */
export function controlsAbove(frame: Element | null): ControlsHost | null {
  for (let at = frame; at && !at.matches(BOUNDARY); at = at.parentElement) {
    const previous = seenBefore(at);
    if (!previous) continue;
    const place = (previous as HTMLElement).dataset.asControls as ControlsPlace | undefined;
    const element = place && previous.querySelector<HTMLElement>('[data-table-controls]');
    return place && element ? { place, element } : null;
  }
  return null;
}

/**
 * Where a table's own controls go: into the line right above it, so that "Columns" never has a row of its own under one
 * that has room for it. They come before the table in the document either way, so the keyboard meets them in the order the
 * eye does. The page is asked again after every render, because the line above can come and go.
 */
export function useTableControlsHost(frame: RefObject<HTMLElement | null>): ControlsHost | null {
  const [host, setHost] = useState<ControlsHost | null>(null);
  useLayoutEffect(() => {
    const next = controlsAbove(frame.current);
    setHost((current) => (current?.element === next?.element ? current : next));
  });
  return host;
}
