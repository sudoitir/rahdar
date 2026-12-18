import type { components } from '../../kernel/api/schema.d.ts';
import classes from './GroupHeader.module.css';
import { countWords, TONE_WORDS, type StateCounts } from './state.ts';
import { ToneGlyph } from './ToneGlyph.tsx';

const KIND_WORDS: Record<components['schemas']['TopologyGroup']['kind'], string> = {
  pair: 'pair',
  rack: 'rack',
  quorum: 'controller quorum',
  cluster: 'cluster',
  external: 'outside this cluster',
};

/**
 * What a group says before its tiles: its tone as a glyph and in words, its label, an aggregate of its nodes by state
 * ("18 serving, 1 behind, 1 down"), and its own words. Its disclosure is a button that says whether the group is open and
 * how many nodes it holds. It has a fixed height with the words line always reserved, so a group that turns troubled
 * changes its words and its glyph and moves nothing.
 */
export function GroupHeader({
  group,
  counts,
  nodeCount,
  open,
  controls,
  labelId,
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
  onToggle: () => void;
}>) {
  const words = group.kind === 'quorum' ? null : (group.words ?? (group.tone === 'ok' ? null : TONE_WORDS[group.tone]));
  return (
    <div className={classes.header} data-tone={group.tone}>
      <div className={classes.line}>
        <ToneGlyph tone={group.tone} />
        <span id={labelId} className={classes.label} title={group.label}>
          {group.label}
        </span>
        <span className={classes.kind}>
          {group.label.toLowerCase().includes(KIND_WORDS[group.kind]) ? null : KIND_WORDS[group.kind]}
        </span>
        <button
          type="button"
          className={classes.toggle}
          aria-expanded={open}
          aria-label={
            open
              ? 'Collapse ' + group.label
              : 'Show ' + nodeCount + (nodeCount === 1 ? ' node' : ' nodes') + ' in ' + group.label
          }
          aria-controls={controls}
          onClick={onToggle}
        >
          {open ? 'Collapse' : 'Show ' + nodeCount + (nodeCount === 1 ? ' node' : ' nodes')}
        </button>
      </div>
      <div className={classes.aggregate}>
        <span className={classes.tone} data-tone={group.tone}>
          {TONE_WORDS[group.tone]}
        </span>
        <span>{countWords(counts)}</span>
      </div>
      <div className={classes.words} title={words ?? undefined}>
        {words}
      </div>
    </div>
  );
}
