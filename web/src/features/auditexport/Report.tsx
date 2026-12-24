import type { ReactNode } from 'react';

import { useServerNow, absoluteLabel } from '../../kernel/time/time.ts';
import { Ago } from '../../kernel/time/Ago.tsx';
import { DescriptionList, type DescriptionItem } from '../../ui/DescriptionList.tsx';
import { formatNumber } from '../../ui/number.ts';
import { Section } from '../../ui/Section.tsx';
import type { Chain, Check } from './api.ts';
import { counted, headText, isVerdict, reasonsOf, stepsFor, verdictText, verdictTitle, findingText } from './checks.ts';
import classes from './Integrity.module.css';
import { Mark } from './parts.tsx';

/** What a check found, in a sentence, how old that is, and what it cannot say. */
export function Verdict({ check, chain, latest }: Readonly<{ check?: Check; chain: Chain; latest: boolean }>) {
  const now = useServerNow(30_000);
  if (!check) {
    return (
      <div className={classes.verdict} data-status="none">
        <Mark />
        <div className={classes.said}>
          <p className={classes.title}>Not checked yet</p>
          <p>Whether the audit trail is unchanged is not known until a check has ended.</p>
        </div>
      </div>
    );
  }
  const since = chain.headEntry - check.entries.head;
  return (
    <div className={classes.verdict} data-status={check.status}>
      <Mark status={check.status} />
      <div className={classes.said}>
        <p className={classes.title}>{verdictTitle(check)}</p>
        <p>{verdictText(check)}</p>
        <p className={classes.when}>
          {isVerdict(check) ? 'As of ' : 'Asked for '}
          {absoluteLabel(check.requestedAt)}, <Ago at={check.requestedAt} now={now} />.
          {latest && since > 0 ? ` ${counted(since, 'entry', 'entries')} added since, not checked.` : null}
        </p>
        {isVerdict(check) && check.status !== 'BROKEN' ? <p className={classes.limit}>{headText(check)}</p> : null}
      </div>
    </div>
  );
}

/** What does not match, with what to do now, then what could not be checked. */
export function Found({ check }: Readonly<{ check: Check }>) {
  const { finding, findings } = check;
  const reasons = reasonsOf(check);
  if (!finding && reasons.length === 0) return null;
  return (
    <ul className={classes.found} aria-label="What was found">
      {finding ? (
        <li data-broken>
          <p className={classes.what}>{findingText(finding)}</p>
          {findings > 1 ? (
            <p className={classes.next}>
              The first of {formatNumber(findings)}. The others are at later entries or at the same one.
            </p>
          ) : null}
          <ol className={classes.steps}>
            {stepsFor(finding).map((step) => (
              <li key={step}>{step}</li>
            ))}
          </ol>
        </li>
      ) : null}
      {reasons.map(({ what, next }) => (
        <li key={what}>
          <p className={classes.what}>{what}</p>
          <p className={classes.next}>{next}</p>
        </li>
      ))}
    </ul>
  );
}

function written(from?: string | null, to?: string | null): ReactNode {
  if (!from || !to) return undefined;
  return (
    <>
      Written <span className={classes.moment}>{absoluteLabel(from)}</span> to{' '}
      <span className={classes.moment}>{absoluteLabel(to)}</span>
    </>
  );
}

function factsOf(check: Check) {
  const { entries, records, heads } = check;
  const older = entries.removedByRetention;
  const facts: DescriptionItem[] = [
    {
      term: 'Entries',
      value:
        entries.from == null || entries.to == null
          ? 'None checked'
          : `${formatNumber(entries.from)} to ${formatNumber(entries.to)} checked`,
      hint: older > 0 ? `${counted(older, 'older one was', 'older ones were')} deleted by retention` : undefined,
    },
    {
      term: 'Audit records',
      value: records.complete || records.checked > 0 ? `${formatNumber(records.checked)} match` : 'Not compared',
      hint: written(records.from, records.to),
    },
  ];
  const beyond = [
    records.removedByRetention > 0
      ? `${counted(records.removedByRetention, 'entry has', 'entries have')} no record any more`
      : null,
    records.withoutEntry > 0
      ? `${counted(records.withoutEntry, 'record has', 'records have')} no entry any more`
      : null,
  ].filter((line) => line !== null);
  if (beyond.length > 0) {
    facts.push({ term: 'Out of reach', value: beyond.join(', '), hint: 'Retention, or older than the chain' });
  }
  if (records.later > 0) {
    facts.push({
      term: 'Too new',
      value: counted(records.later, 'record'),
      hint: 'Written while it ran, or just before',
    });
  }
  facts.push(
    {
      term: 'Saved heads',
      value: heads.given === 0 ? 'None given' : `${formatNumber(heads.matched)} of ${formatNumber(heads.given)} match`,
      hint: undefined,
    },
    {
      term: 'Asked by',
      value: check.requestedBy,
      hint: check.finishedAt ? `Ended ${absoluteLabel(check.finishedAt)}` : undefined,
    },
  );
  return facts;
}

/** What exactly was checked: the numbers behind the sentence. */
export function CheckFacts({ check }: Readonly<{ check: Check }>) {
  return (
    <Section title="What was checked" headingLevel={3}>
      <DescriptionList items={factsOf(check)} aligned />
    </Section>
  );
}
