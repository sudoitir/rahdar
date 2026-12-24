import { Anchor, Code, VisuallyHidden } from '@mantine/core';
import { IconArrowRight } from '@tabler/icons-react';
import { Link } from '@tanstack/react-router';

import { branding } from '../../branding.ts';
import { DescriptionList, type DescriptionItem } from '../../ui/DescriptionList.tsx';
import { operationPath } from '../../ui/held.ts';
import { Section } from '../../ui/Section.tsx';
import { formatNumber } from '../../ui/number.ts';
import { useMe } from '../auth/api.ts';
import { useCan } from '../auth/useCan.ts';
import type { OperationDetail } from '../operations/api.ts';
import { affectedLabel, STATE as RUN_STATE } from '../operations/words.ts';
import { Ago } from '../time/Ago.tsx';
import { absoluteLabel, timesInWords, useServerNow } from '../time/time.ts';
import type { HeldDisplayRow, HeldOperationDetail } from './api.ts';
import { ClusterName } from './ClusterName.tsx';
import { sameText, valueText } from './columns.tsx';
import { ExpiresIn } from './ExpiresIn.tsx';
import classes from './Request.module.css';
import { bulkRunPath, requestText, saysPlace } from './requestText.ts';
import { STATE, eventWord, signedInWith } from './words.ts';

type Detail = Readonly<{ detail: HeldOperationDetail }>;

/** A value that is set, one that takes the place of another, or one that goes. */
function RowValue({ row }: Readonly<{ row: HeldDisplayRow }>) {
  const same = sameText(row);
  if (same) return <>{timesInWords(same)}</>;
  const from = row.from == null ? null : timesInWords(valueText(row.from, ''));
  const to = row.to == null ? null : timesInWords(valueText(row.to, ''));
  if (from === null) return <>{to ?? 'Not set'}</>;
  if (to === null) return <del className={classes.gone}>{from}</del>;
  return (
    <span className={classes.turns}>
      <span className={classes.before}>{from}</span>
      <IconArrowRight size="1em" aria-hidden className={classes.arrow} />
      <VisuallyHidden>becomes</VisuallyHidden>
      <span className={classes.after}>{to}</span>
    </span>
  );
}

/** The other clusters it acts on. One the reader may not see is still counted: it takes part in who may approve. */
function OtherClusters({ detail }: Detail) {
  const seen = detail.alsoActsOn.filter((other) => other.clusterId);
  const unseen = detail.alsoActsOn.length - seen.length;
  return (
    <>
      {seen.map((other) => (
        <div key={other.clusterId}>
          <ClusterName id={other.clusterId!} name={other.name} />
        </div>
      ))}
      {unseen > 0 ? <div>{unseen === 1 ? '1 cluster you cannot see' : `${unseen} clusters you cannot see`}</div> : null}
    </>
  );
}

/** Where it acts, as far as the title does not say it. */
function places(detail: HeldOperationDetail): DescriptionItem[] {
  const { operation, clusterName, environmentName, effect } = detail;
  const said = (name: string | null | undefined) =>
    name != null && (saysPlace(operation.summary, name) || saysPlace(effect?.detail ?? '', name));
  const items: DescriptionItem[] = [];
  if (operation.clusterId && !said(clusterName)) {
    items.push({ term: 'Cluster', value: <ClusterName id={operation.clusterId} name={clusterName} /> });
  }
  const others = detail.alsoActsOn.filter((other) => !said(other.name));
  if (others.length > 0) items.push({ term: 'Also acts on', value: <OtherClusters detail={detail} /> });
  if (environmentName && !said(environmentName)) items.push({ term: 'Environment', value: environmentName });
  return items;
}

/** Names with a hyphen stay on one line, unless one is too long for that. */
function Unbroken({ text }: Readonly<{ text: string }>) {
  return text.split(/(\S+-\S+)/).map((part, i) =>
    i % 2 === 1 && part.length <= 32 ? (
      <span key={i} className={classes.name}>
        {part}
      </span>
    ) : (
      part
    ),
  );
}

/** What the request does: a sentence, what is new or different, and how far it reaches, each said once. */
export function Change({
  detail,
  closed = false,
  linked = false,
}: Readonly<{
  detail: HeldOperationDetail;
  closed?: boolean;
  /** The outcome above has the way to the run already. */
  linked?: boolean;
}>) {
  const { lead, more, rows, reach } = requestText(detail);
  const { effect, operation } = detail;
  const items: DescriptionItem[] = [
    ...rows.map((row) => ({ term: row.label, value: <RowValue row={row} /> })),
    ...places(detail),
  ];
  if (reach) items.push({ term: 'Affects', value: reach });
  const unknown = !effect
    ? 'How much it affects could not be estimated.'
    : effect.count === 0 && !lead
      ? 'Nothing is there now, or its size is not known.'
      : null;
  // A policy and a bulk run always have rows, so what follows them is never all there is.
  if (!lead && !more && !unknown && items.length === 0) return null;
  const change = (
    <div className={classes.change}>
      {lead ? (
        <p className={closed ? classes.text : classes.lead}>
          <Unbroken text={lead} />
        </p>
      ) : null}
      {more ? <p className={classes.text}>{more}</p> : null}
      {unknown ? <p className={classes.text}>{unknown}</p> : null}
      {items.length > 0 ? <DescriptionList items={items} label="The change" aligned /> : null}
      <Hindsight detail={detail} />
      {linked ? null : <BulkRun detail={detail} />}
    </div>
  );
  return closed ? <Section title="As it was asked">{change}</Section> : change;
}

const DAY = 86_400_000;

/** How many of the latest changes a policy that is made, changed or deleted here covers. */
function Hindsight({ detail }: Detail) {
  const now = useServerNow(30_000);
  const { hindsight } = detail;
  if (!hindsight) return null;
  const { changes, held, heldBefore, untold, examples } = hindsight;
  const whole = now - Date.parse(hindsight.since) > 29 * DAY;
  const when = whole ? 'in the last 30 days' : `since ${absoluteLabel(hindsight.since)}`;
  const of = (count: number) =>
    `${count === 0 ? 'none' : formatNumber(count)} of ${formatNumber(changes)} ${changes === 1 ? 'change' : 'changes'} ${when}`;
  let said: string;
  if (changes === 0) said = `No change was made ${when} that this could be tried on.`;
  else if (held == null) said = `It covers ${of(heldBefore ?? 0)}.`;
  else if (heldBefore == null) said = `Would have held ${of(held)}.`;
  else
    said = `Would have held ${of(held)}, ${held === heldBefore ? 'as it does now' : `instead of ${formatNumber(heldBefore)}`}.`;
  return (
    <section className={classes.hindsight} aria-label="Tried on earlier changes">
      <p>{said}</p>
      {examples.length > 0 ? (
        <ul className={classes.examples} aria-label="For example">
          {examples.map((example) => (
            <li key={example.id}>
              <Anchor component={Link} to={operationPath(example.id)} size="sm">
                {example.summary}
              </Anchor>
              <span className={classes.quiet}>
                <Ago at={example.at} now={now} />
              </span>
            </li>
          ))}
        </ul>
      ) : null}
      {untold > 0 ? (
        <p className={classes.quiet}>
          {formatNumber(untold)} more cannot be judged: their kind, size or clusters were not recorded.
        </p>
      ) : null}
    </section>
  );
}

/** The way to every queue of a bulk run. */
export function BulkRun({ detail }: Detail) {
  const path = bulkRunPath(detail);
  return path ? (
    <Anchor component={Link} to={path} size="sm">
      See each queue
    </Anchor>
  ) : null;
}

type At = 'done' | 'now' | 'ahead' | 'part' | 'bad' | 'off';
/** How the last step looks, by the tone of the state it ended in. */
const ENDED = { neutral: 'done', info: 'done', warning: 'part', danger: 'bad' } as const;

type Step = Readonly<{ name: string; at: At; who?: string | null; when?: string | null; note?: string }>;

function decision(detail: HeldOperationDetail): Step {
  const { operation } = detail;
  const when = operation.decidedAt ?? operation.finishedAt;
  switch (operation.state) {
    case 'HELD':
      return { name: 'Waits for a decision', at: 'now' };
    case 'REJECTED':
      return { name: STATE.REJECTED.word, at: 'done', who: operation.approverUsername, when };
    case 'CANCELLED':
      return { name: STATE.CANCELLED.word, at: 'done', when, who: closedBy(detail, 'CANCELLED') };
    case 'EXPIRED':
      return { name: STATE.EXPIRED.word, at: 'done', when: when ?? operation.expiresAt };
    default:
      return { name: STATE.APPROVED.word, at: 'done', who: operation.approverUsername, when };
  }
}

/** Who closed it, when the record names somebody: Rahdar closes requests too. */
const closedBy = ({ events }: HeldOperationDetail, kind: string) =>
  events.find((event) => event.kind === kind)?.actorUsername;

/** The run and its result: one step, since there is nothing between the two to wait for or to read. */
function running(detail: HeldOperationDetail, ran?: OperationDetail): Step {
  const { operation, mode } = detail;
  const run = ran?.operation;
  switch (operation.state) {
    case 'HELD':
      return { name: 'Runs', at: 'ahead', note: 'Once, as soon as it is approved' };
    case 'APPROVED':
      return mode === 'BY_REQUESTER'
        ? {
            name: 'Runs',
            at: 'now',
            note: `When ${detail.mine ? 'you complete' : `${operation.requesterUsername} completes`} it`,
          }
        : { name: 'Runs next', at: 'now' };
    case 'EXECUTING':
      return { name: STATE.EXECUTING.word, at: 'now' };
    case 'REJECTED':
    case 'CANCELLED':
    case 'EXPIRED':
      return { name: 'Did not run', at: 'off' };
    default: {
      const state = run && run.state !== 'SUCCEEDED' ? RUN_STATE[run.state] : STATE[operation.state];
      const over = !run || run.endedAt != null;
      const affected =
        !detail.outcomeDetail && run?.affected ? affectedLabel(run.affected, run.type, ran?.steps ?? []) : undefined;
      return {
        name: state.word,
        at: !over ? 'now' : ENDED[state.tone],
        when: run?.endedAt ?? operation.finishedAt,
        note: affected,
      };
    }
  }
}

/** From the request to its result: what happened, by whom and when, and what comes next. */
export function Progress({ detail, run }: Readonly<{ detail: HeldOperationDetail; run?: OperationDetail }>) {
  const now = useServerNow(30_000);
  const { operation } = detail;
  const steps: Step[] = [
    { name: 'Requested', at: 'done', who: operation.requesterUsername, when: operation.requestedAt },
    decision(detail),
    running(detail, run),
  ];
  return (
    <ol className={classes.progress} aria-label="Progress">
      {steps.map((step) => (
        <li
          key={step.name}
          className={classes.step}
          data-at={step.at}
          aria-current={step.at === 'now' ? 'step' : undefined}
        >
          <span className={classes.stepName}>{step.name}</span>
          {step.who || step.when ? (
            <p>
              {step.who}
              {step.who && step.when ? ', ' : null}
              {step.when ? <Ago at={step.when} now={now} /> : null}
            </p>
          ) : null}
          {step.note ? <p>{step.note}</p> : null}
        </li>
      ))}
    </ol>
  );
}

/** The id the server gives the rule that holds changes to approvals although no policy covers them. */
const INTEGRITY = 'integrity';

function PolicyNames({ policies }: Readonly<{ policies: readonly { id: string; name: string }[] }>) {
  const { can } = useCan();
  return policies.map((policy, i) => (
    <span key={policy.id}>
      {i === 0 ? null : i === policies.length - 1 ? ' and ' : ', '}
      {can('approval:manage') ? (
        <Anchor component={Link} to={`/admin/approvals/${policy.id}`} inherit>
          {policy.name}
        </Anchor>
      ) : (
        policy.name
      )}
    </span>
  ));
}

/** Which policies hold it and what they ask, in words. */
function Policy({ detail }: Detail) {
  const { policyRule: rule, policy, effect, operation } = detail;
  if (!rule) return <p className={classes.quiet}>Held by {policy.name ?? policy.id}.</p>;
  const own = rule.policies.filter((p) => p.id !== INTEGRITY);
  const open = operation.state === 'HELD';
  // Who decides without the factor is told so where they decide.
  const factor = open && rule.mfaRequired && (!detail.canDecide || detail.mfaVerified);
  return (
    <p className={classes.quiet}>
      {own.length > 0 ? (
        <>
          Held by <PolicyNames policies={own} />.{' '}
        </>
      ) : null}
      {own.length < rule.policies.length ? 'A change to approvals always needs a second person. ' : null}
      {open && effect && effect.count > 1 && rule.tolerancePct > 0 && !requestText(detail).listed
        ? `May affect up to ${rule.tolerancePct}% more than approved. `
        : null}
      {factor ? 'Approving it needs a second factor.' : null}
    </p>
  );
}

/** Who asks, how they were signed in, how long there is, and what holds it. */
export function Asks({ detail, refresh }: Readonly<{ detail: HeldOperationDetail; refresh: () => void }>) {
  const { operation } = detail;
  const signedIn =
    operation.authKind === 'SESSION'
      ? 'Signed in to the console'
      : `With ${signedInWith(operation.authKind, detail.tokenName).replace(/^Assistant/, 'an assistant')}`;
  const waits = operation.state === 'HELD';
  const completes = operation.state === 'APPROVED' && detail.mode === 'BY_REQUESTER';
  return (
    <>
      <div className={classes.asks}>
        <h2 className={classes.asker}>{detail.mine ? 'You asked' : `${operation.requesterUsername} asked`}</h2>
        <p className={classes.quiet}>{signedIn}</p>
        {waits || completes ? (
          <ExpiresIn
            from={(completes ? operation.decidedAt : null) ?? operation.requestedAt}
            at={operation.expiresAt}
            to={waits ? 'decide' : 'complete'}
            onExpired={refresh}
          />
        ) : null}
      </div>
      <Policy detail={detail} />
    </>
  );
}

/** Who may decide it now, by name, the reader first. */
export function Deciders({ detail }: Detail) {
  const me = useMe();
  const { approvers, approverHint } = detail;
  // It is said over the page already, with what to do.
  if (detail.noApprover) return null;
  if (!approvers) return approverHint ? <p className={classes.quiet}>{approverHint} can decide it.</p> : null;
  const own = me.data?.username;
  const others = approvers.usernames.filter((name) => name !== own);
  const names = [...(others.length < approvers.usernames.length ? ['you'] : []), ...others];
  if (names.length === 0)
    return (
      <p className={classes.quiet}>
        {detail.canDecide ? 'Nobody can approve it now. You can reject it.' : 'Nobody can approve it now.'}
      </p>
    );
  if (names.length === 1 && !approvers.more) {
    return <p className={classes.quiet}>Only {names[0]} can decide it.</p>;
  }
  return (
    <p className={classes.quiet}>
      Can decide: {names.join(', ')}
      {approvers.more ? ' and others' : ''}.
    </p>
  );
}

/** What only somebody who looks into it needs: ids, versions, exact times and every recorded event. */
export function Technical({ detail }: Detail) {
  const { operation, policyRule } = detail;
  const events = [...detail.events].sort((a, b) => a.seq - b.seq);
  const items: DescriptionItem[] = [
    { term: 'Request', value: <Code>{operation.id}</Code> },
    { term: 'Operation', value: <Code>{`${operation.type} v${detail.typeVersion}`}</Code> },
  ];
  if (policyRule) {
    items.push({
      term: 'Policies',
      value: policyRule.policies.map((p) => (
        <div key={p.id}>{p.id === INTEGRITY ? 'Built-in rule for approvals' : `${p.name}, version ${p.version}`}</div>
      )),
    });
  } else {
    items.push({
      term: 'Policy',
      value: `${detail.policy.name ?? detail.policy.id}, version ${detail.policy.version}`,
    });
  }
  items.push({
    term: operation.state === 'HELD' ? 'Expires' : 'Would expire',
    value: absoluteLabel(operation.expiresAt),
  });
  if (events.length > 0) {
    items.push({
      term: 'History',
      value: (
        <ol className={classes.history} aria-label="History">
          {events.map((event) => (
            <li key={event.seq}>
              {absoluteLabel(event.at)} {eventWord(event)} by {event.actorUsername ?? branding.productName}
              {event.detail ? `: ${event.detail}` : ''}
            </li>
          ))}
        </ol>
      ),
    });
  }
  return (
    <details className={classes.technical}>
      <summary>Technical details</summary>
      <DescriptionList aligned items={items} label="Technical details" />
    </details>
  );
}
