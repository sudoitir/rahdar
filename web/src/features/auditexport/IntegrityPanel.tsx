import { useState } from 'react';
import { Anchor, Button, Group, Progress, Text } from '@mantine/core';
import { Link, useNavigate, useSearch } from '@tanstack/react-router';

import { branding } from '../../branding.ts';
import { NotRefreshed } from '../../kernel/api/NotRefreshed.tsx';
import { problemSlug } from '../../kernel/approvals/api.ts';
import { useCan } from '../../kernel/auth/useCan.ts';
import { Ago } from '../../kernel/time/Ago.tsx';
import { absoluteLabel, useServerNow } from '../../kernel/time/time.ts';
import { useDisplayZone } from '../../kernel/time/timezone.ts';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { operationPath } from '../../ui/held.ts';
import { LoadingState } from '../../ui/LoadingState.tsx';
import { Notice } from '../../ui/Notice.tsx';
import { formatNumber } from '../../ui/number.ts';
import { PermissionGate } from '../../ui/PermissionGate.tsx';
import { permissionGate, type GateVerdict } from '../../ui/permissionGate.ts';
import { Section } from '../../ui/Section.tsx';
import { HOLD, useActiveHolds, useAuditRetention } from '../auditfeed/index.ts';
import {
  CHAIN,
  HANDED_OVER,
  useCancelCheck,
  useChain,
  useChecks,
  useEntryTimes,
  useKeepers,
  usePendingStop,
  useStartCheck,
  useTurnOn,
  type Chain,
  type Check,
} from './api.ts';
import { counted, earlierFinding, isVerdict, standingOf, STATUS_WORDS } from './checks.ts';
import { CompareDialog, TurnOffDialog } from './dialogs.tsx';
import classes from './Integrity.module.css';
import { KeepHead, Mark } from './parts.tsx';
import { CheckFacts, Found, Verdict } from './Report.tsx';
import { timedEntries, timelineOf } from './timeline.ts';
import { TrailLine } from './TrailLine.tsx';

/** Before it was ever on: what it shows, what it does not, what it costs. Turning it on takes nothing away. */
function Offer() {
  const start = useTurnOn();
  return (
    <>
      <div className={classes.verdict} data-status="none">
        <Mark />
        <div className={classes.said}>
          <p className={classes.title}>Nobody can prove yet that the audit trail is unchanged</p>
          <p>The audit chain links every record to the one before it, so a later change shows.</p>
        </div>
      </div>
      <div className={classes.offer}>
        <Section title="It shows" headingLevel={3}>
          <ul>
            <li>Records changed, added or deleted in the database after they were chained, usually within seconds.</li>
            <li>What retention deleted, apart from what somebody else did.</li>
          </ul>
        </Section>
        <Section title="It does not show" headingLevel={3}>
          <ul>
            <li>Whether a record was true when it was written.</li>
            <li>
              That the newest records were cut off, or the whole chain rewritten, unless you save its head elsewhere.
            </li>
          </ul>
        </Section>
        <Section title="It costs" headingLevel={3}>
          <ul>
            <li>
              A second copy of each audit record, with the personal data in it. It is kept 90 days unless you change
              that under{' '}
              <Anchor component={Link} to="/admin" search={{ tab: 'data' } as never} inherit>
                Data
              </Anchor>
              .
            </li>
            <li>While it is behind, old audit records wait for it, 30 days by default.</li>
          </ul>
        </Section>
      </div>
      <Text size="sm">After an upgrade, turn it on once every instance runs this release.</Text>
      {start.error ? <ErrorState variant="inline" error={start.error} /> : null}
      <div>
        <Button loading={start.isPending} onClick={() => start.mutate()}>
          Turn on the audit chain
        </Button>
      </div>
    </>
  );
}

/** Whether entries are being added, when they are not or not in time. It comes before what the last check said. */
function ChainNotice({ chain }: Readonly<{ chain: Chain }>) {
  const now = useServerNow(30_000);
  const start = useTurnOn();
  const standing = standingOf(chain, now);
  if (standing === 'off') {
    return (
      <Notice
        tone="warning"
        title="The audit chain is off"
        action={
          <Button size="xs" variant="default" loading={start.isPending} onClick={() => start.mutate()}>
            Turn on
          </Button>
        }
      >
        {chain.switchedBy ? `${chain.switchedBy} turned it off ${absoluteLabel(chain.switchedAt)}. ` : null}
        Records written since have no entry. Turning it on adds those that are still there.
        {start.error ? <ErrorState variant="inline" error={start.error} /> : null}
      </Notice>
    );
  }
  if (standing !== 'failing' && standing !== 'behind') return null;
  const waiting = chain.waitingSince ? (
    <>
      {' '}
      The oldest record without an entry was written <Ago at={chain.waitingSince} now={now} />.
    </>
  ) : null;
  return (
    <Notice
      tone="warning"
      title={standing === 'failing' ? 'Records cannot be added to the chain' : 'The chain is behind'}
      action={
        standing === 'failing' ? (
          <Button component={Link} to="/admin" search={{ tab: 'data' } as never} size="xs" variant="default">
            View jobs
          </Button>
        ) : undefined
      }
    >
      {standing === 'failing'
        ? `It failed ${counted(chain.failures, 'time')} in a row and is tried again by itself. The log names the cause.`
        : 'It catches up by itself. A long database transaction can hold it up.'}
      {waiting}
    </Notice>
  );
}

/** A check that runs, whoever asked for it: one at a time, so it is everybody's. */
function RunningCheck({ check }: Readonly<{ check: Check }>) {
  const now = useServerNow(1_000);
  const cancel = useCancelCheck();
  const { entries, records } = check;
  const all = Math.max(1, entries.head - entries.removedByRetention);
  const comparing = entries.checked >= all;
  return (
    <Notice
      tone="info"
      title={`${check.requestedBy} is checking the trail`}
      action={
        <Button size="xs" variant="default" loading={cancel.isPending} onClick={() => cancel.mutate(check.id)}>
          Cancel this check
        </Button>
      }
    >
      {comparing
        ? `The entries follow each other. Now comparing them with the audit records: ${formatNumber(records.checked)} match so far.`
        : `${formatNumber(entries.checked)} of ${formatNumber(all)} entries read.`}{' '}
      Asked for <Ago at={check.requestedAt} now={now} />. You can leave this page.
      {comparing ? null : (
        <Progress mt="xs" size="sm" value={(entries.checked / all) * 100} aria-label="Entries read" />
      )}
      {cancel.error && problemSlug(cancel.error) !== 'audit-verification-ended' ? (
        <ErrorState variant="inline" error={cancel.error} />
      ) : null}
    </Notice>
  );
}

const checkSearch = (id?: string) => ({ tab: 'integrity', check: id }) as never;

function Earlier({ checks, shown }: Readonly<{ checks: readonly Check[]; shown?: Check }>) {
  const [all, setAll] = useState(false);
  const now = useServerNow(30_000);
  const FEW = 8;
  return (
    <Section title="Checks" headingLevel={3} description="The last 100 are kept.">
      <ul className={classes.list} aria-label="Checks">
        {(all ? checks : checks.slice(0, FEW)).map((check) => (
          <li key={check.id} className={`${classes.item} ${classes.verdict}`} data-status={check.status}>
            <Mark status={check.status} inList />
            <div>
              {check.status === 'RUNNING' ? (
                <Text size="sm">{STATUS_WORDS.RUNNING}</Text>
              ) : (
                <Anchor
                  component={Link}
                  to="/admin"
                  search={checkSearch(check.id)}
                  resetScroll={false}
                  aria-current={check.id === shown?.id ? 'true' : undefined}
                  size="sm"
                >
                  {STATUS_WORDS[check.status]}
                </Anchor>
              )}
              <p className={classes.next}>
                {check.finding?.text ??
                  (check.entries.from != null && check.entries.to != null
                    ? `Entries ${formatNumber(check.entries.from)} to ${formatNumber(check.entries.to)}`
                    : 'No entry checked')}
              </p>
            </div>
            <span className={classes.when}>
              {check.requestedBy}, <Ago at={check.requestedAt} now={now} />
            </span>
          </li>
        ))}
      </ul>
      {!all && checks.length > FEW ? (
        <Group>
          <Button variant="default" size="xs" onClick={() => setAll(true)}>
            Show all {formatNumber(checks.length)}
          </Button>
        </Group>
      ) : null}
    </Section>
  );
}

/** The chain once it has been on: how it stands, what the last check said, and the ways on. */
function Standing({ chain, checks }: Readonly<{ chain: Chain; checks: readonly Check[] }>) {
  const { check: asked } = useSearch({ strict: false }) as { check?: string };
  const { can, loading } = useCan();
  const now = useServerNow(30_000);
  const mayKnowHolds = !loading && can(HOLD);
  const retention = useAuditRetention(mayKnowHolds);
  const holds = useActiveHolds(mayKnowHolds);
  const pending = usePendingStop();
  const [stopping, setStopping] = useState(false);

  const running = checks.find(({ status }) => status === 'RUNNING');
  const latest = checks.find(isVerdict);
  const chosen = checks.find(({ id, status }) => id === asked && status !== 'RUNNING');
  const shown = chosen ?? latest;
  const isLatest = shown === latest;
  const unfinished = checks.find(({ status }) => status !== 'RUNNING' && status !== 'CANCELLED');
  const earlier = shown && isLatest ? earlierFinding(checks, shown) : undefined;

  const onLine = isLatest ? running : undefined;
  const times = useEntryTimes(timedEntries(chain, shown, onLine));
  const line = timelineOf({
    chain,
    check: shown,
    running: onLine,
    times,
    retention: retention.data,
    holds: holds.data?.data,
    now,
  });

  return (
    <>
      <ChainNotice chain={chain} />
      {pending.data ? (
        <Notice
          tone="info"
          title="Turning it off waits for a second person"
          action={
            <Button component={Link} to={operationPath(pending.data.id)} variant="default" size="xs">
              View request
            </Button>
          }
        >
          Asked by {pending.data.username}, <Ago at={pending.data.askedAt} now={now} />. Until then the chain goes on.
        </Notice>
      ) : null}
      {running ? <RunningCheck check={running} /> : null}
      {!running && unfinished?.status === 'FAILED' && isLatest ? (
        <Notice tone="warning" title="The last check did not finish">
          That says nothing about the trail. Check again; if it stops again, the log names the cause.
        </Notice>
      ) : null}
      {isLatest ? null : (
        <Notice
          tone="info"
          title="This is an earlier check"
          action={
            <Button component={Link} to="/admin" search={checkSearch()} resetScroll={false} variant="default" size="xs">
              Show the latest
            </Button>
          }
        />
      )}
      <Verdict check={shown} chain={chain} latest={isLatest} />
      {earlier ? (
        <Notice
          tone="warning"
          title="An earlier check found something"
          action={
            <Button
              component={Link}
              to="/admin"
              search={checkSearch(earlier.id)}
              resetScroll={false}
              variant="default"
              size="xs"
            >
              View that check
            </Button>
          }
        >
          {earlier.finding?.text} Later checks no longer see it, which does not mean that it was put right.
        </Notice>
      ) : null}
      {shown ? <Found check={shown} /> : null}
      {line ? (
        <TrailLine
          line={line}
          chain={chain}
          check={shown}
          running={onLine}
          retention={retention.data}
          holds={holds.data?.data.length}
        />
      ) : null}
      {chain.headEntry === 0 ? (
        <Text size="sm">The chain has no entry yet. The first ones come within seconds of the next audit record.</Text>
      ) : (
        <div className={classes.pair}>
          {shown ? (
            <CheckFacts check={shown} />
          ) : running ? null : (
            <Text size="sm">Start a check to see how far the trail can be proven.</Text>
          )}
          <KeepHead chain={chain} />
        </div>
      )}
      {checks.length > 0 ? <Earlier checks={checks} shown={shown} /> : null}
      {chain.running ? (
        <Section
          title="The chain"
          headingLevel={3}
          description={
            <>
              {chain.switchedBy ? `Turned on by ${chain.switchedBy}, ` : 'On since '}
              {absoluteLabel(chain.switchedAt)}.
            </>
          }
        >
          {pending.data ? null : (
            <div>
              <Button variant="danger" size="xs" onClick={() => setStopping(true)}>
                Turn off…
              </Button>
            </div>
          )}
          <TurnOffDialog chain={chain} opened={stopping} onClose={() => setStopping(false)} />
        </Section>
      ) : null}
    </>
  );
}

/** Administration, Audit trail, Integrity: whether the trail is as it was written, since when and up to where. */
/** A plugin that keeps the trail as well. Its hand-over is with the plugin, where it is disabled. */
function Keepers() {
  const { can, loading } = useCan();
  const { data } = useKeepers(!loading && HANDED_OVER.every((permission) => can(permission)));
  return data?.map(({ pluginId, startedAt, outlook }) => (
    <Notice
      key={pluginId}
      tone="neutral"
      title={`${pluginId} keeps an audit chain too`}
      action={
        <Button
          component={Link}
          to="/admin"
          search={{ tab: 'plugins', plugin: pluginId } as never}
          size="xs"
          variant="default"
        >
          Open the plugin
        </Button>
      }
    >
      {startedAt && outlook
        ? `${formatNumber(outlook.copied)} of ${formatNumber(outlook.chainEntries)} entries are copied here.`
        : `${branding.productName} can go on with it.`}
    </Notice>
  ));
}

export function IntegrityPanel() {
  useDisplayZone();
  const navigate = useNavigate();
  const { can, loading } = useCan();
  const allowed = loading || can(CHAIN);
  const mayRead = !loading && allowed;
  const chain = useChain(mayRead);
  const checks = useChecks(mayRead);
  const start = useStartCheck();
  const [comparing, setComparing] = useState(false);

  const never = chain.data && standingOf(chain.data, 0) === 'never';
  const running = checks.data?.find(({ status }) => status === 'RUNNING');
  let verdict: GateVerdict = permissionGate(allowed, CHAIN, { loading, scope: 'installation' });
  if (running) {
    verdict = { kind: 'blocked', reason: `${running.requestedBy} is checking already. One check runs at a time.` };
  } else if (chain.data?.headEntry === 0) verdict = { kind: 'blocked', reason: 'The chain has no entry yet.' };
  const blocked = verdict.kind === 'blocked';
  // A check somebody else began in that moment shows by itself.
  const failed = start.error && problemSlug(start.error) !== 'audit-verification-running' ? start.error : null;
  const showLatest = () => void navigate({ to: '/admin', search: checkSearch(), resetScroll: false } as never);

  const actions = never ? null : (
    <PermissionGate verdict={verdict} what="checking the trail">
      <Group gap="xs">
        <Button size="xs" variant="default" disabled={blocked} onClick={() => setComparing(true)}>
          Compare with a saved head…
        </Button>
        <Button
          size="xs"
          disabled={blocked}
          loading={start.isPending}
          onClick={() => start.mutate([], { onSuccess: showLatest })}
        >
          Check now
        </Button>
      </Group>
    </PermissionGate>
  );
  const error = chain.data ? null : chain.error;
  return (
    <Section title="Integrity" actions={actions}>
      {allowed ? null : (
        <Notice tone="neutral" title="You cannot see the integrity of the audit trail">
          It needs the {CHAIN} permission. An administrator can grant it to one of your roles.
        </Notice>
      )}
      {failed ? <ErrorState variant="inline" error={failed} /> : null}
      {error ? <ErrorState error={error} onRetry={() => void chain.refetch()} /> : null}
      <NotRefreshed query={chain.isError ? chain : checks} />
      {checks.isError && !checks.data ? (
        <ErrorState variant="inline" error={checks.error} onRetry={() => void checks.refetch()} />
      ) : null}
      {mayRead && !error && (!chain.data || (checks.isPending && !never)) ? (
        <LoadingState label="Loading the audit chain" blockSize="24rem" />
      ) : null}
      <Keepers />
      {never ? <Offer /> : null}
      {chain.data && !never && checks.data ? <Standing chain={chain.data} checks={checks.data} /> : null}
      <CompareDialog opened={comparing} onClose={() => setComparing(false)} onStarted={showLatest} />
    </Section>
  );
}
