import type { CSSProperties } from 'react';
import { VisuallyHidden } from '@mantine/core';

import type { GraphMeasure } from './api.ts';
import { beyondLimit, measureFraction, measureValueWords, measureWords } from './graphFacts.ts';
import classes from './Measures.module.css';

/**
 * One load figure: its label, its value in the words of its unit, and a small bar of how full it is where it
 * has a scale. A figure the system does not report reads "Not reported", never zero, and says why on
 * its title. A value beyond its limit is stated as it is, and the bar stops at the edge; the words say "over".
 * `full` is the panel's form: the limit in the words, the reason in the text, a longer bar.
 */
export function MeasureRow({ measure, full = false }: Readonly<{ measure: GraphMeasure; full?: boolean }>) {
  const fraction = measureFraction(measure);
  const over = beyondLimit(measure);
  const side = measure.limitKind === 'floor' ? 'below its minimum' : 'over its limit';
  const unreported = measure.value === null || measure.value === undefined;
  const words = full ? measureWords(measure) : measureValueWords(measure);
  return (
    <div
      className={full ? `${classes.row} ${classes.panel}` : classes.row}
      data-over={over || undefined}
      data-unreported={unreported || undefined}
    >
      <span className={classes.label}>{measure.label}</span>{' '}
      <span className={classes.value} title={measure.reason ?? undefined}>
        {words}
        {over ? <VisuallyHidden> ({side})</VisuallyHidden> : null}
        {over && full ? `, ${side}` : null}
      </span>{' '}
      {fraction === null ? null : (
        <span
          className={classes.bar}
          aria-hidden="true"
          style={{ '--fill': `${Math.round(Math.min(1, Math.max(0, fraction)) * 100)}%` } as CSSProperties}
        />
      )}
    </div>
  );
}
