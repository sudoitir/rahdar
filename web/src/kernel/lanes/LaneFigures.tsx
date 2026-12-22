import classes from './LaneFigures.module.css';
import { rate } from './readings.ts';

/**
 * The figures of the lane a page leads with, on one baseline over its three parts: what arrives at its start, what
 * waits, what leaves at its end.
 */
export function LaneFigures({
  arriving,
  waiting,
  sign,
  leaving,
  word = 'waiting',
  size = 'lead',
  bedAt,
  without = 'No rates reported',
}: Readonly<{
  arriving: number | null;
  waiting: string;
  /** "≈" or "≥" before a figure that is not exact. */
  sign?: string;
  leaving: number | null;
  /** After the figure: what it counts, and of how much when it could not count all. */
  word?: string;
  /** `beside` is for a pane beside a list: the same figures in the room it has. */
  size?: 'lead' | 'beside';
  /** Where the lane's channel starts under them, so that what waits stands on it. */
  bedAt?: string;
  /** Said in place of the rates when there is neither: that the system reports none, or that they are not known. */
  without?: string;
}>) {
  const known = arriving !== null || leaving !== null;
  return (
    <div className={classes.figures} data-size={size}>
      {known ? <Rate value={arriving} word="in" room={bedAt} /> : null}
      <span className={classes.waiting}>
        <strong>
          {sign ? <span className={classes.sign}>{sign}</span> : null}
          {waiting}
        </strong>
        <span className={classes.word}>{word}</span>
      </span>
      {known ? <Rate value={leaving} word="out" /> : <span className={classes.word}>{without}</span>}
    </div>
  );
}

function Rate({ value, word, room }: Readonly<{ value: number | null; word: string; room?: string }>) {
  return (
    <span className={classes.rate} style={room ? { minInlineSize: room, marginInlineEnd: '-2rem' } : undefined}>
      <b>{value === null ? 'Unknown' : rate(value)}</b>
      <span className={classes.word}>/s {word}</span>
    </span>
  );
}
