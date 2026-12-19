import { IconClock } from '@tabler/icons-react';

import { Section } from '../Section.tsx';
import { StatusBadge } from '../StatusBadge.tsx';
import { countWords, type AttentionCount } from './attentionFact.ts';
import classes from './HealthSummary.module.css';
import type { OverviewLink, OverviewTone } from './links.ts';
import { OverviewAnchor } from './OverviewLink.tsx';
import { Placeholder } from './Placeholder.tsx';

export interface HealthSummaryProps {
  title?: string;
  headingLevel?: 2 | 3;
  /** The state in a word or two, such as "Degraded". */
  verdict: string;
  /**
   * What the verdict is the state of, shown as its term: "Cluster". Left out, the verdict stands alone (a review's
   * own count of findings needs no term).
   */
  verdictLabel?: string;
  tone: OverviewTone;
  /**
   * The open items of the attention list beside the card, by severity (`attentionCounts`), shown as their own
   * marker in their own tone beside the verdict, so a verdict that reads as all-clear never stands alone over
   * critical items. An empty list says "None"; `null` (the list is incomplete) shows nothing.
   */
  attention?: readonly AttentionCount[] | null;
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

const COUNT_TONE = { critical: 'danger', warning: 'warning' } as const;

/**
 * One card that says whether a view is all right, and why not when it is not. Two markers, each with its term: the
 * verdict (the state of the cluster, as the header and the estate say it) and the open items by severity, each a word
 * in a badge whose colour only emphasises it, and only for a fault. They never merge: a cluster the server calls
 * Healthy with two critical alerts open reads "Cluster Healthy · Open items 2 critical". The card keeps the verdict in
 * a polite live region, so a change of verdict is announced and a refresh that says the same thing is not.
 */
export function HealthSummary({
  title = 'Health',
  headingLevel = 2,
  verdict,
  verdictLabel,
  tone,
  attention,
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
          <Placeholder label="Loading the cluster's overview" lines={2} />
        </Section>
      </div>
    );
  }
  const verdictBadge = (
    <span aria-live="polite">
      <StatusBadge tone={tone}>{verdict}</StatusBadge>
    </span>
  );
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
          {verdictLabel || attention ? (
            <dl className={classes.markers}>
              <div className={classes.marker}>
                {verdictLabel ? <dt className={classes.term}>{verdictLabel}</dt> : null}
                <dd className={classes.badges}>{verdictBadge}</dd>
              </div>
              {attention ? (
                <div className={classes.marker}>
                  <dt className={classes.term}>Open items</dt>
                  <dd className={classes.badges}>
                    {attention.length === 0 ? (
                      <StatusBadge tone="neutral">None</StatusBadge>
                    ) : (
                      attention.map((item) => (
                        <StatusBadge key={item.severity} tone={COUNT_TONE[item.severity]}>
                          {countWords(item)}
                        </StatusBadge>
                      ))
                    )}
                  </dd>
                </div>
              ) : null}
            </dl>
          ) : (
            verdictBadge
          )}
          {/* One run of text, so a narrow card wraps it between words and never leaves a separator at a line's end. */}
          {facts.length > 0 ? <span className={classes.facts}>{facts.join(' · ')}</span> : null}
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
