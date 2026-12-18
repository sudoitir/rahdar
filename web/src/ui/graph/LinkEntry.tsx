import { linkWords } from './linkWords.ts';
import { ToneGlyph } from './ToneGlyph.tsx';
import type { Tone } from './state.ts';
import classes from './LinkEntry.module.css';

export function LinkEntry({
  tone,
  directed,
  count,
  words,
  broken,
  from,
  to,
}: Readonly<{
  tone: Tone;
  directed: boolean;
  count?: number | null;
  words: string;
  broken: boolean;
  /** The names of the nodes it joins; absent where the place already says them (a pair). */
  from?: string;
  to?: string;
}>) {
  return (
    <span className={classes.entry} data-tone={tone} data-broken={broken || undefined}>
      <ToneGlyph tone={tone} scale="sm" />
      <span className={classes.words}>{linkWords({ from, to, directed, count, words, broken })}</span>
    </span>
  );
}
