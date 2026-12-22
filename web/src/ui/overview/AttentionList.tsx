import { useId, useRef, useState } from 'react';
import { Button, VisuallyHidden } from '@mantine/core';

import { Section } from '../Section.tsx';
import { StatusBadge } from '../StatusBadge.tsx';
import { MiddleTruncate } from '../table/MiddleTruncate.tsx';
import { useTruncated } from '../useTruncated.ts';
import classes from './AttentionList.module.css';
import type { OverviewLink } from './links.ts';
import { OverviewAnchor } from './OverviewLink.tsx';
import { Placeholder } from './Placeholder.tsx';
import { formatNumber } from '../number.ts';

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

/** How many rows show before "Show all": enough for the worst, few enough that the figures stay in view. */
const ATTENTION_SHOWN = 7;

/** Rows that say the same thing of the same subject, from the same source, shown once with how many there are. */
interface Group {
  row: AttentionRow;
  count: number;
}

function groupRows(rows: readonly AttentionRow[]): Group[] {
  const groups = new Map<string, Group>();
  for (const row of rows) {
    const key = [row.severity, row.subject, row.source, row.words].join('\u0000');
    const group = groups.get(key);
    if (group) group.count += 1;
    else groups.set(key, { row, count: 1 });
  }
  return [...groups.values()];
}

function Row({ row, count }: Readonly<{ row: AttentionRow; count: number }>) {
  const words = useTruncated<HTMLSpanElement>(row.words);
  const { word, tone } = SEVERITY[row.severity];
  return (
    <li className={classes.row}>
      <span>
        <StatusBadge tone={tone}>{word}</StatusBadge>
      </span>
      {/* Shortened in the middle, so subjects that share a prefix keep the tail that tells them apart. */}
      <span className={classes.subject} title={row.subject}>
        <MiddleTruncate text={row.subject} />
        {count > 1 ? (
          <span className={classes.count}>
            <span aria-hidden="true">×{formatNumber(count)}</span>
            <VisuallyHidden>, {formatNumber(count)} items</VisuallyHidden>
          </span>
        ) : null}
      </span>
      <span className={classes.source}>{row.source}</span>
      <span ref={words.ref} className={classes.words} title={words.truncated ? row.words : undefined}>
        {row.words}
      </span>
      <span className={classes.since}>{row.since ?? ''}</span>
      <span className={classes.open}>
        {row.open ? <OverviewAnchor link={row.open} ariaLabel={`Open ${row.subject}`} /> : null}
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
  const [all, setAll] = useState(false);
  const listId = useId();
  const toggle = useRef<HTMLButtonElement>(null);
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
  const groups = groupRows(rows);
  const capped = groups.length > ATTENTION_SHOWN;
  const shown = capped && !all ? groups.slice(0, ATTENTION_SHOWN) : groups;
  const showFewer = () => {
    setAll(false);
    // The list shrinks above the button: keep the button, which keeps the focus, where the reader is.
    requestAnimationFrame(() => toggle.current?.scrollIntoView({ block: 'nearest' }));
  };
  let description: string | undefined;
  // One total: when the server listed only the most severe, the header says how many of the total are listed.
  if (total === 1) description = '1 item';
  else if (total > 0)
    description =
      more > 0
        ? `${formatNumber(total)} items, the ${rows.length} most severe listed`
        : `${formatNumber(total)} items, most severe first`;
  return (
    <Section title={title} headingLevel={headingLevel} description={description}>
      <VisuallyHidden aria-live="polite">{announcement}</VisuallyHidden>
      {rows.length > 0 ? (
        <div className={classes.frame}>
          <ul id={listId} className={classes.list} aria-label={title}>
            {shown.map((group) => (
              <Row key={group.row.id} row={group.row} count={group.count} />
            ))}
          </ul>
        </div>
      ) : (
        <p className={classes.empty}>
          {complete ? 'Nothing needs attention.' : 'Nothing reported needs attention, but this list is incomplete.'}
        </p>
      )}
      {capped || more > 0 ? (
        <div className={classes.footer}>
          {capped ? (
            <Button
              ref={toggle}
              size="compact-sm"
              variant="default"
              aria-expanded={all}
              aria-controls={listId}
              onClick={all ? showFewer : () => setAll(true)}
            >
              {all ? `Show the ${ATTENTION_SHOWN} most severe` : `Show ${groups.length - ATTENTION_SHOWN} more`}
            </Button>
          ) : null}
          {more > 0 && (all || !capped) ? (
            <p className={classes.quiet}>
              and {formatNumber(more)} more, not shown. The {rows.length} most severe are listed.
            </p>
          ) : null}
        </div>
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
