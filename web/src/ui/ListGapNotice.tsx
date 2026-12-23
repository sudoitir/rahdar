import { Fragment, useId, useState, type ReactNode } from 'react';
import { Button, Collapse } from '@mantine/core';
import { IconAlertTriangle, IconChevronRight, IconInfoCircle } from '@tabler/icons-react';

import type { components } from '../kernel/api/schema.d.ts';
import { ICON } from './icons.ts';
import { Snippet } from './RemedyBlock.tsx';
import classes from './ListGapNotice.module.css';

export type ListGap = components['schemas']['ListGap'];

/** How many reasons stand above a list before the rest wait behind a button, so they never push the list away. */
const SHOWN = 3;

/** What to grant, once for each with its commands, and the reasons each command is for: two lists may want the same right. */
function grantsOf(gaps: readonly ListGap[]) {
  const seen = new Map<string, Map<string, string[]>>();
  for (const { grant, snippet, reason } of gaps) {
    if (!grant) continue;
    const commands = seen.get(grant) ?? new Map<string, string[]>();
    seen.set(grant, commands.set(snippet ?? '', [...(commands.get(snippet ?? '') ?? []), reason]));
  }
  return [...seen].map(([grant, commands]) => ({ grant, commands: [...commands] }));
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
  named = false,
  action,
  link,
}: Readonly<{
  gaps: readonly ListGap[] | undefined;
  /** Show what to grant from the start, for a list that has nothing else to show. */
  open?: boolean;
  /** The gaps are of several clusters: each command says which of the reasons it is for. */
  named?: boolean;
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
  const several = named && ordered.filter((gap) => gap.grant).length > 1;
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
            <div className={classes.list}>
              {grants.map(({ grant, commands }) => (
                <div key={grant} className={classes.grant}>
                  <span>{grant}</span>
                  {commands.map(([snippet, reasons]) => {
                    const said = several || commands.length > 1;
                    return (
                      <Fragment key={snippet}>
                        {said ? reasons.map((reason) => <strong key={reason}>{reason}</strong>) : null}
                        {snippet ? (
                          <Snippet code={snippet} label={`Command: ${said ? reasons.join('; ') : grant}`} />
                        ) : null}
                      </Fragment>
                    );
                  })}
                </div>
              ))}
            </div>
            {action ? <div className={classes.actions}>{action}</div> : null}
          </div>
        </Collapse>
      ) : null}
    </div>
  );
}
