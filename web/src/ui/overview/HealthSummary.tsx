import { IconClock } from '@tabler/icons-react';

import { LoadingState } from '../LoadingState.tsx';
import { Section } from '../Section.tsx';
import { StatusBadge } from '../StatusBadge.tsx';
import classes from './HealthSummary.module.css';
import type { OverviewLink, OverviewTone } from './links.ts';
import { OverviewAnchor } from './OverviewLink.tsx';

export interface HealthSummaryProps {
  title?: string;
  headingLevel?: 2 | 3;
  /** The state in a word or two, such as "Degraded". */
  verdict: string;
  tone: OverviewTone;
  /** What the verdict rests on, already worded: "5 of 6 nodes answered", "degraded since 11:52 (first seen)". */
  facts: readonly string[];
  /** The reasons, at most five. */
  notes: readonly string[];
  /** How many more reasons there are than `notes` holds. */
  notesMore?: number;
  /** A sentence, only when what is shown is stale or could not be read: "Figures last read 4 min ago." */
  freshness?: string | null;
  /** The one thing to do about it. */
  action?: OverviewLink | null;
  loading?: boolean;
}

/**
 * One card that says whether a view is all right, and why not when it is not. The verdict is a word in a badge (colour
 * only emphasises it, and only for a fault); the card keeps it in a polite live region, so a change of verdict is
 * announced and a refresh that says the same thing is not.
 */
export function HealthSummary({
  title = 'Health',
  headingLevel = 2,
  verdict,
  tone,
  facts,
  notes,
  notesMore = 0,
  freshness,
  action,
  loading = false,
}: Readonly<HealthSummaryProps>) {
  if (loading) {
    return (
      <div className={classes.frame}>
        <Section title={title} headingLevel={headingLevel} variant="card">
          <LoadingState label="Loading the cluster's overview" blockSize="3.5rem" />
        </Section>
      </div>
    );
  }
  return (
    <div className={classes.frame} data-tone={tone === 'neutral' ? undefined : tone}>
      <Section
        title={title}
        headingLevel={headingLevel}
        variant="card"
        actionsBeside
        actions={
          action ? (
            <span className={classes.action}>
              <OverviewAnchor link={action} />
            </span>
          ) : undefined
        }
      >
        <div className={classes.line}>
          <span aria-live="polite">
            <StatusBadge tone={tone}>{verdict}</StatusBadge>
          </span>
          {facts.length > 0 ? <span>{facts.join(' · ')}</span> : null}
        </div>
        {notes.length > 0 ? (
          <ul className={classes.notes} aria-label="Why">
            {notes.map((note) => (
              <li key={note}>{note}</li>
            ))}
          </ul>
        ) : null}
        {notesMore > 0 ? <p className={classes.more}>and {notesMore} more</p> : null}
        {freshness ? (
          <p className={classes.freshness} data-stale={tone === 'neutral' ? undefined : true}>
            <IconClock className={classes.icon} aria-hidden="true" />
            {freshness}
          </p>
        ) : null}
      </Section>
    </div>
  );
}
