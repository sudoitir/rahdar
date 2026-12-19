import { useState } from 'react';
import { VisuallyHidden } from '@mantine/core';

import { Section } from '../Section.tsx';
import { StatusBadge } from '../StatusBadge.tsx';
import { useTruncated } from '../useTruncated.ts';
import classes from './AttentionList.module.css';
import type { OverviewLink } from './links.ts';
import { OverviewAnchor } from './OverviewLink.tsx';
import { Placeholder } from './Placeholder.tsx';

export interface AttentionRow {
  id: string;
  severity: 'critical' | 'warning' | 'info';
  subject: string;
  /** Where it comes from: "Alert", "Kafka", "Setup review", "Stalled". */
  source: string;
  words: string;
  /** Already worded: "since 11:58", "first seen 11:52". */
  since?: string | null;
  /** Where to act on it; its label is "Open". */
  open?: OverviewLink | null;
}

export interface AttentionListProps {
  title?: string;
  headingLevel?: 2 | 3;
  rows: readonly AttentionRow[];
  /** How many more there are than `rows` holds. */
  more?: number;
  /** Every source that applies answered, so an empty list means nothing needs attention. */
  complete: boolean;
  /** What could not be included, one sentence each. */
  notes: readonly string[];
  loading?: boolean;
}

const SEVERITY = {
  critical: { word: 'Critical', tone: 'danger' },
  warning: { word: 'Warning', tone: 'warning' },
  info: { word: 'Info', tone: 'neutral' },
} as const;

function Row({ row }: Readonly<{ row: AttentionRow }>) {
  const { ref, truncated } = useTruncated<HTMLSpanElement>(row.subject);
  const words = useTruncated<HTMLSpanElement>(row.words);
  const { word, tone } = SEVERITY[row.severity];
  return (
    <li className={classes.row}>
      <span>
        <StatusBadge tone={tone}>{word}</StatusBadge>
      </span>
      <span ref={ref} className={classes.subject} title={truncated ? row.subject : undefined}>
        {row.subject}
      </span>
      <span className={classes.source}>{row.source}</span>
      <span ref={words.ref} className={classes.words} title={words.truncated ? row.words : undefined}>
        {row.words}
      </span>
      <span className={classes.since}>{row.since ?? ''}</span>
      <span className={classes.open}>
        {row.open ? <OverviewAnchor link={row.open} ariaLabel={`${row.open.label} ${row.subject}`} /> : null}
      </span>
    </li>
  );
}

/**
 * What needs the operator, most severe first. It says so when nothing does, and says it is incomplete when a source
 * did not answer, so an empty list is never read as a clean bill. A row that appears after a refresh is announced
 * politely, once, and nothing moves.
 */
export function AttentionList({
  title = 'Needs attention',
  headingLevel = 2,
  rows,
  more = 0,
  complete,
  notes,
  loading = false,
}: Readonly<AttentionListProps>) {
  const ids = rows.map((row) => row.id);
  const key = ids.join('\n');
  const [lastKey, setLastKey] = useState(key);
  const [seen, setSeen] = useState<ReadonlySet<string>>(() => new Set(ids));
  const [announcement, setAnnouncement] = useState('');
  if (key !== lastKey) {
    const fresh = ids.filter((id) => !seen.has(id)).length;
    setLastKey(key);
    setSeen(new Set(ids));
    if (fresh === 0) setAnnouncement('');
    else setAnnouncement(fresh === 1 ? '1 new item needs attention' : `${fresh} new items need attention`);
  }

  if (loading) {
    return (
      <Section title={title} headingLevel={headingLevel}>
        <Placeholder label="Loading the cluster's overview" rows={3} />
      </Section>
    );
  }
  const total = rows.length + more;
  let description: string | undefined;
  if (total > 0) description = total === 1 ? '1 item' : `${total} items, most severe first`;
  return (
    <Section title={title} headingLevel={headingLevel} description={description}>
      <VisuallyHidden aria-live="polite">{announcement}</VisuallyHidden>
      {rows.length > 0 ? (
        <div className={classes.frame}>
          <ul className={classes.list} aria-label={title}>
            {rows.map((row) => (
              <Row key={row.id} row={row} />
            ))}
          </ul>
        </div>
      ) : (
        <p className={classes.empty}>
          {complete ? 'Nothing needs attention.' : 'Nothing reported needs attention, but this list is incomplete.'}
        </p>
      )}
      {more > 0 ? (
        <p className={classes.quiet}>
          and {more} more, not shown. The {rows.length} most severe are listed.
        </p>
      ) : null}
      {notes.length > 0 ? (
        <ul className={classes.notes} aria-label="Not included">
          {notes.map((note) => (
            <li key={note}>{note}</li>
          ))}
        </ul>
      ) : null}
    </Section>
  );
}
