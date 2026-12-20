import { VisuallyHidden } from '@mantine/core';

import classes from './Placeholder.module.css';

/**
 * A region of an overview page while it first loads, in the one loading form the page uses: bars where the lines will
 * be, at the region's final size, breathing like the figures' skeletons, so the page never mixes spinners and
 * placeholders. `rows` draws table-like rows divided by hairlines; `lines` draws lines of text in a card.
 */
export function Placeholder({
  label,
  rows,
  lines,
}: Readonly<{
  /** What is loading, read aloud, not shown. */
  label: string;
  rows?: number;
  lines?: number;
}>) {
  const count = rows ?? lines ?? 1;
  return (
    <output className={classes.root} aria-busy="true" data-kind={rows === undefined ? 'lines' : 'rows'}>
      {Array.from({ length: count }, (_, index) => (
        <span key={index} className={classes.line} aria-hidden="true">
          <span className={classes.bar} data-index={index % 4} />
        </span>
      ))}
      <VisuallyHidden>{label}</VisuallyHidden>
    </output>
  );
}
