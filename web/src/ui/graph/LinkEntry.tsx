import { VisuallyHidden } from '@mantine/core';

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
  quiet = false,
  oneLine = false,
}: Readonly<{
  tone: Tone;
  directed: boolean;
  count?: number | null;
  words: string;
  broken: boolean;
  /** The names of the nodes it joins; absent where the place already says them (a pair). */
  from?: string;
  to?: string;
  /** Said elsewhere already: the glyph alone shows it, and the words are there for a screen reader only. */
  quiet?: boolean;
  /** Keep to one line, ending in an ellipsis, where the place has room for one (between a pair's tiles). */
  oneLine?: boolean;
}>) {
  const text = linkWords({ from, to, directed, count, words, broken });
  return (
    <span
      className={classes.entry}
      data-tone={tone}
      data-broken={broken || undefined}
      data-one-line={oneLine || undefined}
      data-quiet={quiet || undefined}
    >
      <ToneGlyph tone={tone} scale="sm" />
      {quiet ? (
        <VisuallyHidden>{text}</VisuallyHidden>
      ) : (
        <span className={classes.words} title={text}>
          {text}
        </span>
      )}
    </span>
  );
}
