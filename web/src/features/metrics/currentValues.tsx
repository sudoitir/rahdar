import { IconArrowDownRight, IconArrowUpRight, IconMinus } from '@tabler/icons-react';

import type { Figure } from '../../ui/overview/FigureBand.tsx';
import classes from './currentValues.module.css';

/**
 * The four numbers an operator arrives for, stated rather than inferred from the right-hand edge of a line
 * (ADR-0055).
 *
 * A metric with no recent sample says so. Rendering a dash as `0` is the dangerous version: on this page a zero
 * ingress rate and an unsampled ingress rate mean entirely different things and lead to opposite actions.
 */
export interface CurrentValue {
  label: string;
  unit: string;
  /** Current value, or `null` when nothing recent enough exists to state one. */
  value: number | null;
  /** Value at the start of the window, for stating movement. */
  since: number | null;
  format: (value: number) => string;
}

/** The arrow and the word for a change: none, up or down. */
function movement(flat: boolean, delta: number) {
  if (flat) return { Icon: IconMinus, word: 'unchanged' };
  return delta > 0 ? { Icon: IconArrowUpRight, word: 'up' } : { Icon: IconArrowDownRight, word: 'down' };
}

/**
 * Movement across the window. The direction is a word and an arrow, never the colour alone, and it carries no colour at
 * all, because a rising subscription depth is not by itself something wrong.
 */
function Movement({ delta, format }: Readonly<{ delta: number | null; format: (value: number) => string }>) {
  if (delta === null) return <>no comparison in this window</>;
  const flat = Math.abs(delta) < Number.EPSILON;
  const { Icon, word } = movement(flat, delta);
  return (
    <span className={classes.movement}>
      <Icon size="0.875rem" aria-hidden="true" />
      <span>
        {word}
        {flat ? '' : ` ${format(Math.abs(delta))}`} over the window
      </span>
    </span>
  );
}

/** The current values as the figures of a band: a value never sampled is unavailable, with why, and never zero. */
export function currentFigures(values: readonly CurrentValue[]): Figure[] {
  return values.map(({ label, unit, value, since, format }) => ({
    key: label,
    label,
    value: value === null ? null : format(value),
    unit,
    state: value === null ? 'unavailable' : 'exact',
    reason: value === null ? 'Not sampled recently enough to state a value.' : null,
    detail: <Movement delta={value !== null && since !== null ? value - since : null} format={format} />,
  }));
}
