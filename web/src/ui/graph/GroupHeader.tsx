import { IconChevronRight } from '@tabler/icons-react';

import type { components } from '../../kernel/api/schema.d.ts';
import classes from './GroupHeader.module.css';
import { countWords, TONE_WORDS, type StateCounts } from './state.ts';
import { ToneGlyph } from './ToneGlyph.tsx';

const MIXED = /^mixed versions:\s*/i;
const ALL_SERVING = /^\d+ of \d+ serving$/;
/** The server's words for how many nodes serve, which the counts line says already. */
const SERVING_WORDS = /^\d+ of \d+ nodes? serving$/;

const KIND_WORDS: Record<components['schemas']['TopologyGroup']['kind'], string> = {
  pair: 'pair',
  rack: 'rack',
  quorum: 'controller quorum',
  cluster: 'cluster',
  external: 'outside this cluster',
};

/**
 * What a group says before its tiles, as a title bar. Line 1 is the button that opens and closes it (a chevron, its tone
 * as a glyph, its label) and, at its end, the verdict only when it is not healthy ("Degraded"), then the aggregate by
 * state ("18 serving, 1 behind, 1 down"), and for a collapsed group the number of nodes it holds. Below it are the
 * group's own words, in two lines at most with room for two always reserved (one when collapsed), so a group that turns
 * troubled changes its words and its glyph and moves nothing. A group with no words of its own fills those lines with
 * quiet facts (`summary`: its busiest node, its version), so the room kept for words is never blank. Brokers outside the cluster say so instead of
 * a verdict, and count the ones no link reports a state for as "not linked".
 */
export function GroupHeader({
  group,
  counts,
  nodeCount,
  open,
  controls,
  labelId,
  reserveWords = true,
  summary = [],
  wordLines = 2,
  onToggle,
}: Readonly<{
  group: components['schemas']['TopologyGroup'];
  counts: StateCounts;
  nodeCount: number;
  open: boolean;
  /** The id of the region the button opens and closes. */
  controls: string;
  /** The id the group's region is named by. */
  labelId: string;
  /** Keep room for the group's two lines of words even when it has none; a quorum band, which has none, does not. */
  reserveWords?: boolean;
  /** What the line kept for the words says when the group has none: quiet facts, one per line, two at most. */
  summary?: readonly string[];
  /**
   * How many lines it keeps for its words when open: two, or one where every group of its kind keeps one (a pair, whose
   * words Needs attention and the panel also say whole). Collapsed, it keeps one.
   */
  wordLines?: 1 | 2;
  onToggle: () => void;
}>) {
  const external = group.kind === 'external';
  // A version mix is a warning of its own: its verdict says so, and its words then name only the versions.
  const mixed = group.tone === 'warn' && MIXED.test(group.words ?? '');
  const verdict = mixed ? 'Mixed versions' : TONE_WORDS[group.tone];
  // The verdict is in the counts' line already, so a troubled group with no words of its own does not repeat it here.
  const said = group.kind === 'quorum' || SERVING_WORDS.test(group.words ?? '');
  const words = said ? null : mixed ? group.words!.replace(MIXED, '') : (group.words ?? null);
  const lines = open ? wordLines : 1;
  const quiet = words ? [] : summary.slice(0, lines);
  const countText = countWords(counts, external ? { unknown: 'not linked' } : {});
  // A store with one node is a broker, not a pair of them.
  const alone = group.kind === 'pair' && nodeCount === 1;
  const kind =
    external || alone || group.label.toLowerCase().includes(KIND_WORDS[group.kind]) ? null : KIND_WORDS[group.kind];
  const nodes = nodeCount + (nodeCount === 1 ? ' node' : ' nodes');
  return (
    <div className={classes.header} data-tone={group.tone}>
      <div className={classes.grid}>
        <div className={classes.line}>
          <button
            type="button"
            className={classes.toggle}
            aria-expanded={open}
            aria-label={open ? 'Collapse ' + group.label : 'Show ' + nodes + ' in ' + group.label}
            aria-controls={controls}
            onClick={onToggle}
          >
            <IconChevronRight className={classes.chevron} aria-hidden="true" />
            <ToneGlyph tone={group.tone} />
            <span id={labelId} className={classes.label} title={group.label}>
              {group.label}
            </span>
          </button>
          {kind ? <span className={classes.kind}>{kind}</span> : null}
        </div>
        <div className={classes.aggregate}>
          {external ? (
            <span className={classes.tone}>Outside this cluster</span>
          ) : group.tone === 'ok' ? null : (
            <span className={classes.tone} data-tone={group.tone}>
              {verdict}
            </span>
          )}
          <span>{countText}</span>
          {/* "20 of 20 serving" already says how many nodes it holds. */}
          {open || ALL_SERVING.test(countText) ? null : <span className={classes.quiet}>· {nodes}</span>}
        </div>
        {reserveWords || words ? (
          <div
            className={classes.words}
            data-reserved={reserveWords || undefined}
            data-open={open}
            data-lines={lines}
            data-summary={words ? undefined : true}
            title={words ?? undefined}
          >
            {words ??
              quiet.map((line) => (
                <span key={line} className={classes.summary} title={line}>
                  {line}
                </span>
              ))}
          </div>
        ) : null}
      </div>
    </div>
  );
}
