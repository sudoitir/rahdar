import classes from './LaneFigures.module.css';
import { rate } from './readings.ts';
import { Signed } from './Signed.tsx';

/**
 * The figures of the lane a page leads with, on one baseline over its three parts: what arrives at its start, what
 * waits, what leaves at its end.
 */
export function LaneFigures({
  arriving,
  waiting,
  sign,
  rateSign,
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
  /** "≥" before both rates when they leave out a node that does not answer. */
  rateSign?: string;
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
      {known ? <Rate value={arriving} sign={rateSign} word="in" room={bedAt} /> : null}
      <span className={classes.waiting}>
        <strong>
          <Signed sign={sign}>{waiting}</Signed>
        </strong>
        <span className={classes.word}>{word}</span>
      </span>
      {known ? <Rate value={leaving} sign={rateSign} word="out" /> : <span className={classes.word}>{without}</span>}
    </div>
  );
}

function Rate({
  value,
  sign,
  word,
  room,
}: Readonly<{ value: number | null; sign?: string; word: string; room?: string }>) {
  return (
    <span className={classes.rate} style={room ? { minInlineSize: room, marginInlineEnd: '-2rem' } : undefined}>
      <b>{value === null ? 'Unknown' : <Signed sign={sign}>{rate(value)}</Signed>}</b>
      <span className={classes.word}>/s {word}</span>
    </span>
  );
}
