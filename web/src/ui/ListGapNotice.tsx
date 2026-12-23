import { useId, useState, type ReactNode } from 'react';
import { Button, Collapse } from '@mantine/core';
import { IconAlertTriangle, IconChevronRight, IconInfoCircle } from '@tabler/icons-react';

import type { components } from '../kernel/api/schema.d.ts';
import { ICON } from './icons.ts';
import { Snippet } from './RemedyBlock.tsx';
import classes from './ListGapNotice.module.css';

export type ListGap = components['schemas']['ListGap'];

/** How many reasons stand above a list before the rest wait behind a button, so they never push the list away. */
const SHOWN = 3;

/** What to grant, once for each: two lists may be short for want of the same right. */
function grantsOf(gaps: readonly ListGap[]) {
  const seen = new Map<string, { grant: string; snippet?: string }>();
  for (const { grant, snippet } of gaps) {
    if (grant) seen.set(`${grant}\u0000${snippet ?? ''}`, { grant, snippet: snippet ?? undefined });
  }
  return [...seen.entries()];
}

/**
 * Why a list may be shorter than the truth, and what to allow so that it is whole. Rows that may be missing get one
 * quiet line, because a narrow account is often meant to be narrow; rows that are known to be missing get a warning.
 *
 * <p>Nothing is shown when there are no `gaps`.
 */
export function ListGapNotice({
  gaps,
  open = false,
  action,
  link,
}: Readonly<{
  gaps: readonly ListGap[] | undefined;
  /** Show what to grant from the start, for a list that has nothing else to show. */
  open?: boolean;
  /** What to do once the access is granted; stands under the grants. */
  action?: ReactNode;
  /** The next step where there is nothing to grant. */
  link?: ReactNode;
}>) {
  const id = useId();
  const [toggled, setToggled] = useState<boolean | null>(null);
  const [all, setAll] = useState(false);
  if (!gaps || gaps.length === 0) return null;

  // What is known to be missing is said first.
  const ordered = [...gaps].sort((a, b) => Number(b.certain) - Number(a.certain));
  const shown = all || ordered.length <= SHOWN + 1 ? ordered : ordered.slice(0, SHOWN);
  const more = ordered.length - shown.length;
  const grants = grantsOf(ordered);
  const opened = toggled ?? open;
  return (
    <div className={classes.root} data-tone={ordered[0].certain ? 'warning' : 'info'} data-notice="">
      <div className={classes.head}>
        <div role="status">
          <ul className={classes.reasons}>
            {shown.map((gap) => (
              <li key={gap.reason} className={classes.reason}>
                {gap.certain ? (
                  <IconAlertTriangle size={ICON.sm} aria-hidden />
                ) : (
                  <IconInfoCircle size={ICON.sm} aria-hidden />
                )}
                <span>{gap.reason}</span>
              </li>
            ))}
          </ul>
        </div>
        {more > 0 ? (
          <Button variant="subtle" size="compact-sm" onClick={() => setAll(true)}>
            {`Show ${more} more`}
          </Button>
        ) : null}
        {grants.length > 0 ? (
          <Button
            variant="subtle"
            size="compact-sm"
            aria-expanded={opened}
            aria-controls={id}
            leftSection={
              <IconChevronRight
                size={ICON.sm}
                aria-hidden
                className={classes.chevron}
                data-open={opened || undefined}
              />
            }
            onClick={() => setToggled(!opened)}
          >
            What to grant
          </Button>
        ) : link ? (
          <span className={classes.link}>{link}</span>
        ) : null}
      </div>
      {grants.length > 0 ? (
        <Collapse expanded={opened} id={id}>
          <div className={classes.grants}>
            {grants.map(([key, { grant, snippet }]) => (
              <div key={key} className={classes.grant}>
                <span>{grant}</span>
                {snippet ? <Snippet code={snippet} label={`Command: ${grant}`} /> : null}
              </div>
            ))}
            {action ? <div className={classes.actions}>{action}</div> : null}
          </div>
        </Collapse>
      ) : null}
    </div>
  );
}
