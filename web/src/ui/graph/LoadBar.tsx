import type { CSSProperties } from 'react';
import { VisuallyHidden } from '@mantine/core';

import {
  beyondLimit,
  measureFraction,
  measureValueWords,
  measureWords,
  overWords,
  type Measure,
} from './measureWords.ts';
import classes from './LoadBar.module.css';

/**
 * One load figure: its label, its value in the words of its unit, and a bar of how full it is where it has a scale. A
 * figure the system does not report reads "Not reported" with its reason on its title, never zero. A value beyond its
 * limit is stated as it is, the bar is full, and the words say it is over its limit (below its minimum for a floor).
 *
 * 'panel' is the panel's form (the limit in the words, a longer bar); 'tile' is a full or compact tile's (the limit in
 * the words); 'cell' is the cell's (the value alone).
 */
export function LoadBar({
  measure,
  variant = 'panel',
}: Readonly<{ measure: Measure; variant?: 'panel' | 'tile' | 'cell' }>) {
  const fraction = measureFraction(measure);
  const over = beyondLimit(measure);
  const side = overWords(measure);
  const unreported = measure.value === null || measure.value === undefined;
  // A tile says a figure it does not report as "Not reported" alone, with the reason on its title.
  const words =
    variant === 'cell' || (variant === 'tile' && unreported) ? measureValueWords(measure) : measureWords(measure);
  let overText = null;
  if (over && variant === 'cell') {
    overText = (
      <>
        <span className={classes.over} aria-hidden="true">
          over
        </span>
        <VisuallyHidden> ({side})</VisuallyHidden>
      </>
    );
  } else if (over && variant === 'tile') {
    overText = <span className={classes.over}>{side}</span>;
  }
  return (
    <span
      className={classes.row}
      data-variant={variant}
      data-over={over || undefined}
      data-unreported={unreported || undefined}
    >
      {variant === 'cell' ? null : <span className={classes.label}>{measure.label}</span>}{' '}
      <span className={classes.value} title={measure.reason ?? undefined}>
        {words}
        {over && variant === 'panel' ? ', ' + side : null}
      </span>
      {overText}{' '}
      {fraction === null ? null : (
        <span
          className={classes.bar}
          aria-hidden="true"
          style={{ '--fill': Math.round(Math.min(1, Math.max(0, fraction)) * 100) + '%' } as CSSProperties}
        />
      )}
    </span>
  );
}
