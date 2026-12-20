import { Fragment, useEffect, useRef, useState, type RefObject } from 'react';
import { VisuallyHidden } from '@mantine/core';

import { Section } from '../Section.tsx';
import { StatusBadge } from '../StatusBadge.tsx';
import classes from './ActivityList.module.css';
import type { OverviewLink, OverviewTone } from './links.ts';
import { OverviewAnchor } from './OverviewLink.tsx';
import { Placeholder } from './Placeholder.tsx';

export interface ActivityRow {
  id: string;
  /** "12:03" today, "18 Dec 23:40" before today. */
  at: string;
  /** The full date and time with its zone, for the title and for assistive technology. */
  atTitle: string;
  /** "Change", "Alert fired", "Alert resolved", "Broker event". */
  kind: string;
  words: string;
  actor?: string | null;
  /** "Failed" (danger), "Partly done" (warning), "Pending" (neutral); none for a success, which is the usual end. */
  outcome?: { words: string; tone: OverviewTone } | null;
  open?: OverviewLink | null;
}

export interface ActivityListProps {
  title?: string;
  headingLevel?: 2 | 3;
  rows: readonly ActivityRow[];
  /** Every source answered, so an empty list means nothing happened; otherwise the list says it is incomplete. */
  complete?: boolean;
  /** What could not be included, one sentence each. */
  notes: readonly string[];
  /** Where the whole history is: "All changes in Audit", "All broker events". */
  links: readonly OverviewLink[];
  loading?: boolean;
}

/**
 * Whether the sentence is cut by its ellipsis now. The link, when there is one, is the box that clips (it is a block
 * a full target tall), so it is measured rather than the cell around it.
 */
function useCut(ref: RefObject<HTMLElement | null>, text: string) {
  const [cut, setCut] = useState(false);
  useEffect(() => {
    const cell = ref.current;
    const box = (cell?.querySelector('a') ?? cell) as HTMLElement | null;
    if (!box) return;
    const measure = () => setCut(box.scrollWidth > box.clientWidth);
    measure();
    if (typeof ResizeObserver === 'undefined') return;
    const observer = new ResizeObserver(measure);
    observer.observe(box);
    return () => observer.disconnect();
  }, [ref, text]);
  return cut;
}

/**
 * One event on one line, in columns every row shares: when, what kind, the sentence (cut with an ellipsis, whole in its
 * title and to assistive technology), who, and how it ended when that is not plain success. A failure or a partly done
 * change takes a badge. A row with somewhere to go is that link as a whole: the sentence is the one tab stop, and its
 * target is stretched over the row.
 */
function Row({ row }: Readonly<{ row: ActivityRow }>) {
  const ref = useRef<HTMLSpanElement>(null);
  const truncated = useCut(ref, row.words);
  return (
    <li className={classes.row} data-link={row.open ? true : undefined}>
      <span className={classes.at}>
        <span aria-hidden="true" title={row.atTitle}>
          {row.at}
        </span>
        <VisuallyHidden>{row.atTitle}</VisuallyHidden>
      </span>
      <span className={classes.kind}>{row.kind}</span>
      <span ref={ref} className={classes.words} title={truncated ? row.words : undefined}>
        {row.open ? (
          <OverviewAnchor link={row.open} quiet>
            {row.words}
          </OverviewAnchor>
        ) : (
          row.words
        )}
      </span>
      <span className={classes.actor}>{row.actor ? `by ${row.actor}` : null}</span>
      <span className={classes.outcome}>
        {row.outcome && row.outcome.tone !== 'neutral' ? (
          <StatusBadge tone={row.outcome.tone}>{row.outcome.words}</StatusBadge>
        ) : null}
        {row.outcome && row.outcome.tone === 'neutral' ? row.outcome.words : null}
      </span>
    </li>
  );
}

/**
 * Recent events of a view, newest first, each a sentence with its time, kind and who did it. A failure or a partly done
 * change takes a badge; a success says nothing. An empty list says what would appear in it, and only when every source
 * answered; otherwise it says the list is incomplete, then why, so a missing source never reads as a quiet cluster.
 */
export function ActivityList({
  title = 'Recent activity',
  headingLevel = 2,
  rows,
  complete = true,
  notes,
  links,
  loading = false,
}: Readonly<ActivityListProps>) {
  if (loading) {
    return (
      <Section title={title} headingLevel={headingLevel}>
        <Placeholder label="Loading the cluster's overview" rows={5} />
      </Section>
    );
  }
  return (
    <Section title={title} headingLevel={headingLevel}>
      {rows.length > 0 ? (
        <div className={classes.frame}>
          <ol className={classes.list} aria-label={title}>
            {rows.map((row) => (
              <Row key={row.id} row={row} />
            ))}
          </ol>
        </div>
      ) : (
        <p className={classes.empty}>
          {complete
            ? 'No recent activity. Console changes, alert firings and broker events on this cluster appear here.'
            : notes.length > 0
              ? 'Recent activity is incomplete.'
              : 'Recent activity is incomplete: not every source answered.'}
        </p>
      )}
      {notes.length > 0 ? (
        <ul className={classes.notes} aria-label="Not included">
          {notes.map((note) => (
            <li key={note}>{note}</li>
          ))}
        </ul>
      ) : null}
      {links.length > 0 ? (
        <p className={classes.links}>
          {links.map((link, index) => (
            <Fragment key={link.to + link.label}>
              {index > 0 ? <span aria-hidden="true">·</span> : null}
              <OverviewAnchor link={link} />
            </Fragment>
          ))}
        </p>
      ) : null}
    </Section>
  );
}
