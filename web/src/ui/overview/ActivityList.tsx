import { Fragment } from 'react';
import { VisuallyHidden } from '@mantine/core';

import { LoadingState } from '../LoadingState.tsx';
import { Section } from '../Section.tsx';
import { StatusBadge } from '../StatusBadge.tsx';
import classes from './ActivityList.module.css';
import type { OverviewLink, OverviewTone } from './links.ts';
import { OverviewAnchor } from './OverviewLink.tsx';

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
  /** "Failed" (danger), "Partly done" (warning), "Succeeded" (neutral). */
  outcome?: { words: string; tone: OverviewTone } | null;
  open?: OverviewLink | null;
}

export interface ActivityListProps {
  title?: string;
  headingLevel?: 2 | 3;
  rows: readonly ActivityRow[];
  /** What could not be included, one sentence each. */
  notes: readonly string[];
  /** Where the whole history is: "All changes in Audit", "All broker events". */
  links: readonly OverviewLink[];
  loading?: boolean;
}

/**
 * Recent events of a view, newest first, each a sentence with its time, kind and who did it. A failure or a partly done
 * change takes a badge; a success is only the word. An empty list says what would appear in it.
 */
export function ActivityList({
  title = 'Recent activity',
  headingLevel = 2,
  rows,
  notes,
  links,
  loading = false,
}: Readonly<ActivityListProps>) {
  if (loading) {
    return (
      <Section title={title} headingLevel={headingLevel}>
        <LoadingState label="Loading the cluster's overview" blockSize="calc(var(--as-row-h) * 5)" />
      </Section>
    );
  }
  return (
    <Section title={title} headingLevel={headingLevel}>
      {rows.length > 0 ? (
        <ol className={classes.list} aria-label={title}>
          {rows.map((row) => (
            <li key={row.id} className={classes.row}>
              <span className={classes.at}>
                <span aria-hidden="true" title={row.atTitle}>
                  {row.at}
                </span>
                <VisuallyHidden>{row.atTitle}</VisuallyHidden>
              </span>
              <span className={classes.kind}>{row.kind}</span>
              <span className={classes.what}>
                {row.open ? <OverviewAnchor link={row.open}>{row.words}</OverviewAnchor> : <span>{row.words}</span>}
                {row.actor ? <span className={classes.quiet}>by {row.actor}</span> : null}
                {row.outcome && row.outcome.tone !== 'neutral' ? (
                  <StatusBadge tone={row.outcome.tone}>{row.outcome.words}</StatusBadge>
                ) : null}
                {row.outcome && row.outcome.tone === 'neutral' ? (
                  <span className={classes.quiet}>{row.outcome.words}</span>
                ) : null}
              </span>
            </li>
          ))}
        </ol>
      ) : (
        <p className={classes.empty}>
          No recent activity. Console changes, alert firings and broker events on this cluster appear here.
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
