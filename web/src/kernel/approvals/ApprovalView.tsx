import { Button, Code, Group, Text } from '@mantine/core';
import { useQuery } from '@tanstack/react-query';
import { Link } from '@tanstack/react-router';

import { DescriptionList, type DescriptionItem } from '../../ui/DescriptionList.tsx';
import { EmptyState } from '../../ui/EmptyState.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { LoadingState } from '../../ui/LoadingState.tsx';
import { Notice } from '../../ui/Notice.tsx';
import { PageHeader } from '../../ui/PageHeader.tsx';
import { Section } from '../../ui/Section.tsx';
import { Stat } from '../../ui/Stat.tsx';
import { StatusBadge } from '../../ui/StatusBadge.tsx';
import { requestAll } from '../api/paging.ts';
import type { components } from '../api/schema.d.ts';
import { useCan } from '../auth/useCan.ts';
import { isOver, type OperationDetail } from '../operations/api.ts';
import { OperationOutcome, OperationSteps } from '../operations/OperationParts.tsx';
import { PutBack } from '../operations/PutBack.tsx';
import { STATE as RUN_STATE } from '../operations/words.ts';
import { useSlot } from '../slots.ts';
import { Ago } from '../time/Ago.tsx';
import { absoluteLabel, useServerNow } from '../time/time.ts';
import { useDisplayZone } from '../time/timezone.ts';
import { isClosed, useHeldOperation, type HeldOperationDetail } from './api.ts';
import classes from './Approvals.module.css';
import { CancelRequest } from './CancelRequest.tsx';
import { ChangeRows } from './ChangeRows.tsx';
import { ClusterName } from './ClusterName.tsx';
import { DecisionPanel } from './DecisionPanel.tsx';
import { ExpiresIn } from './ExpiresIn.tsx';
import { GateNotices } from './GateNotices.tsx';
import { policyFacts } from './policyFacts.tsx';
import { STATE, TRAIT, eventWord, sentenceList, signedInWith } from './words.ts';
import { formatNumber } from '../../ui/number.ts';

type EnvironmentView = components['schemas']['EnvironmentView'];

/**
 * One approval request: what it will do, who asked, what happened to it and, for an approver while it waits, the
 * decision. Every gated operation, Rahdar's or a plugin's, reads the same way, and an installed approval provider adds
 * its own controls through the `approval.decision` slot. Once it ran, `run` says how that went.
 */
export function ApprovalRequest({ id, run }: Readonly<{ id: string; run?: OperationDetail }>) {
  const held = useHeldOperation(id);

  if (held.isPending) return <LoadingState label="Loading the request" blockSize="24rem" />;
  if (held.isError && held.error.status === 404) {
    return (
      <>
        <PageHeader title="Request not found" />
        <EmptyState
          kind="empty"
          title="This request does not exist or you cannot see it"
          description="Only the person who made it and those who may decide it can see it."
          action={
            <Button component={Link} to="/operations" variant="default" size="xs">
              Go to operations
            </Button>
          }
        />
      </>
    );
  }
  if (held.isError) {
    return (
      <>
        <PageHeader title="Approval request" />
        <ErrorState error={held.error} onRetry={() => void held.refetch()} />
      </>
    );
  }
  return <Request detail={held.data} run={run} refresh={() => void held.refetch()} />;
}

/** How the run stands when that differs from the request, which ends as soon as the run has started its work. */
function runBeyond(detail: HeldOperationDetail, run?: OperationDetail) {
  const beyond = detail.operation.state === 'SUCCEEDED' && run && run.operation.state !== 'SUCCEEDED';
  return beyond ? run.operation : undefined;
}

function Request({
  detail,
  run,
  refresh,
}: Readonly<{ detail: HeldOperationDetail; run?: OperationDetail; refresh: () => void }>) {
  const { operation } = detail;
  const beyond = runBeyond(detail, run);
  const state = beyond ? RUN_STATE[beyond.state] : STATE[operation.state];
  const now = useServerNow(30_000);
  useDisplayZone();
  const decision = useSlot('approval.decision');

  return (
    <>
      <PageHeader
        title={operation.summary}
        meta={
          <Group gap="xs" wrap="wrap">
            <StatusBadge tone={state.tone}>{state.word}</StatusBadge>
            <Text size="sm" c="dimmed">
              Requested by {operation.requesterUsername}, <Ago at={operation.requestedAt} now={now} />
            </Text>
          </Group>
        }
        actions={
          detail.canCancel ? <CancelRequest id={operation.id} summary={operation.summary} detail={detail} /> : null
        }
      />

      {operation.state === 'HELD' ? <GateNotices /> : null}
      {beyond ? <OperationOutcome operation={beyond} /> : <Outcome detail={detail} />}

      <Section title={whatHeading(operation.state)}>
        <WhatHappens detail={detail} />
      </Section>

      {detail.policyRule ? (
        <Section title={operation.state === 'HELD' ? 'Why it waits' : 'Why it waited'}>
          <DescriptionList items={policyFacts(detail, detail.policyRule)} aligned />
        </Section>
      ) : null}

      <Section title="Request">
        {detail.requesterLacksPermission && !isClosed(operation.state) ? (
          <Notice tone="warning" title="The requester lost the permission">
            {operation.requesterUsername} no longer holds the permission this operation needs. Rahdar checks it again
            before running, so if it is approved it is refused then and nothing changes.
          </Notice>
        ) : null}
        <DescriptionList items={requestItems(detail, refresh)} aligned />
      </Section>

      {/* The requester's own waiting request has nothing to decide: the outcome above already says who does. */}
      {operation.state === 'HELD' && !detail.mine ? (
        <Section title="Decision">
          {decision.map(({ id, Component }) => (
            <Component key={id} heldOperation={detail} refresh={refresh} />
          ))}
          <DecisionPanel detail={detail} refresh={refresh} />
        </Section>
      ) : null}

      <Section title="Timeline">
        <Timeline detail={detail} now={now} />
      </Section>
      {run?.wayBack && isOver(run.operation.state) ? (
        <Section title="Way back">
          <PutBack wayBack={run.wayBack} summary={operation.summary} />
        </Section>
      ) : null}
      {run && run.steps.length > 0 ? (
        <Section title="Steps">
          <OperationSteps steps={run.steps} />
        </Section>
      ) : null}
    </>
  );
}

/** The heading over what the request does: still ahead of it, done, or what it asked for and never did. */
function whatHeading(state: HeldOperationDetail['operation']['state']): string {
  if (!isClosed(state)) return 'What will happen';
  return state === 'SUCCEEDED' ? 'What it did' : 'What it asked for';
}

/**
 * What became of the request, said first once there is something to say. The header's badge already names the
 * state, so each notice's title says what follows from it.
 */
function Outcome({ detail }: Readonly<{ detail: HeldOperationDetail }>) {
  const { operation } = detail;
  const approver = operation.approverUsername ?? 'An approver';
  const outcome = detail.outcomeDetail;
  switch (operation.state) {
    case 'HELD':
      if (detail.noApprover) return <NobodyCanApprove reason={detail.noApprover} />;
      return detail.mine ? (
        <Notice tone="info" title="Someone else decides">
          It runs only once another person approves it. You can cancel it while it waits, and you are told in your inbox
          when it is decided.
        </Notice>
      ) : null;
    case 'APPROVED':
      return <ApprovedNotice detail={detail} approver={approver} />;
    case 'EXECUTING':
      return (
        <Notice tone="neutral" title="In progress">
          {approver} approved it, and Rahdar is running it now.
        </Notice>
      );
    case 'SUCCEEDED':
      return (
        <Notice tone="neutral" title="Done">
          {outcome ?? 'It ran as requested.'}
        </Notice>
      );
    case 'FAILED':
      return (
        <Notice tone="danger" title="It did not complete">
          {outcome ?? 'It ran and failed.'} Check the target, then request it again if it is still needed.
        </Notice>
      );
    case 'REFUSED':
      return (
        <Notice tone="danger" title="Nothing was changed">
          {outcome ?? 'Rahdar checked it again before running it and refused.'}
        </Notice>
      );
    case 'OUTCOME_UNKNOWN':
      return (
        <Notice tone="warning" title="Check the target">
          {outcome ? `${outcome} ` : ''}Rahdar started it but cannot tell whether it finished, so it will never run it
          again. Check the target first: requesting it again could do it twice.
        </Notice>
      );
    case 'REJECTED':
      return (
        <Notice tone="neutral" title="It will not run">
          {detail.decisionReason ? `${approver} rejected it: “${detail.decisionReason}”` : `${approver} rejected it.`}
        </Notice>
      );
    case 'CANCELLED':
      return (
        <Notice tone="neutral" title="It will not run">
          {operation.requesterUsername} cancelled it.
        </Notice>
      );
    case 'EXPIRED':
      return (
        <Notice tone="neutral" title="It will not run">
          Nobody decided it in time. Request it again if it is still needed.
        </Notice>
      );
  }
}

/** The requester's own request that would wait in vain, with the way to those who could be given the permission. */
function NobodyCanApprove({ reason }: Readonly<{ reason: string }>) {
  const { can } = useCan();
  return (
    <Notice
      tone="warning"
      title="No approver"
      action={
        can('user:admin') ? (
          <Button component={Link} to="/admin" search={{ tab: 'users' } as never} variant="default" size="xs">
            Open users
          </Button>
        ) : undefined
      }
    >
      {reason}
    </Notice>
  );
}

/** An approved request: who completes it, and what the requester does when it is theirs to complete. */
function ApprovedNotice({ detail, approver }: Readonly<{ detail: HeldOperationDetail; approver: string }>) {
  if (detail.mode !== 'BY_REQUESTER') {
    return (
      <Notice tone="neutral" title="Rahdar runs it next">
        {approver} approved it. Rahdar runs it next.
      </Notice>
    );
  }
  if (detail.mine) {
    return (
      <Notice tone="info" title="Approved: complete it yourself">
        {approver} approved it. Submit the same operation again before the request expires to run it; its result is
        shown only to you.
      </Notice>
    );
  }
  return (
    <Notice tone="neutral" title="The requester completes it">
      {approver} approved it. {detail.operation.requesterUsername} completes it.
    </Notice>
  );
}

/** The changes, the estimated effect and where it acts. */
function WhatHappens({ detail }: Readonly<{ detail: HeldOperationDetail }>) {
  const { effect } = detail;
  return (
    <>
      <ChangeRows display={detail.display} clusterId={detail.operation.clusterId} aligned />
      <Stat
        label="Affects"
        value={effect ? formatNumber(effect.count) : null}
        unit={effect?.unit}
        unavailableReason="Rahdar could not estimate the effect. Read the changes above before deciding."
      />
      {effect?.detail ? <Text size="sm">{effect.detail}</Text> : null}
      <DescriptionList items={scopeItems(detail)} aligned />
    </>
  );
}

/** Where the request acts: its cluster and environment by name where they can be read, and its kind. */
function scopeItems(detail: HeldOperationDetail): DescriptionItem[] {
  const { operation } = detail;
  const items: DescriptionItem[] = [];
  if (operation.clusterId) items.push({ term: 'Cluster', value: <ClusterName id={operation.clusterId} /> });
  if (detail.alsoActsOn.length > 0) items.push(otherClusters(detail));
  if (detail.environmentId) items.push({ term: 'Environment', value: <EnvironmentName id={detail.environmentId} /> });
  if (!operation.clusterId && !detail.environmentId) items.push({ term: 'Scope', value: 'This Rahdar installation' });
  items.push({
    term: 'Operation',
    value: (
      <Code>
        {operation.type} v{detail.typeVersion}
      </Code>
    ),
  });
  if (detail.traits.length > 0) {
    items.push({ term: 'Kind of change', value: sentenceList(detail.traits.map((t) => TRAIT[t] ?? t)) });
  }
  return items;
}

/** The other clusters it acts on. One the reader may not see is still counted: it takes part in who may approve. */
function otherClusters({ alsoActsOn, operation, policyRule }: HeldOperationDetail): DescriptionItem {
  const seen = alsoActsOn.filter((other) => other.clusterId);
  const unseen = alsoActsOn.length - seen.length;
  return {
    term: 'Also acts on',
    value: (
      <>
        {seen.map((other) => (
          <div key={other.clusterId}>
            <ClusterName id={other.clusterId!} name={other.name} />
          </div>
        ))}
        {unseen > 0 ? (
          <div>{unseen === 1 ? '1 cluster you cannot see' : `${unseen} clusters you cannot see`}</div>
        ) : null}
      </>
    ),
    hint:
      operation.state === 'HELD' && policyRule ? 'Approving it needs the approver permission on every one.' : undefined,
  };
}

/** An environment's name, for someone who may read environments; its id otherwise. */
function EnvironmentName({ id }: Readonly<{ id: string }>) {
  const { can } = useCan();
  const environments = useQuery({
    queryKey: ['environments'],
    queryFn: () => requestAll<EnvironmentView>('/environments'),
    enabled: can('environment:read'),
  });
  return <>{environments.data?.find((e) => e.id === id)?.name ?? id}</>;
}

function requestItems(detail: HeldOperationDetail, refresh: () => void): DescriptionItem[] {
  const { operation, policy } = detail;
  const items: DescriptionItem[] = [
    { term: 'Requested by', value: operation.requesterUsername },
    { term: 'Signed in with', value: signedInWith(operation.authKind, detail.tokenName) },
    { term: 'Requested', value: absoluteLabel(operation.requestedAt) },
  ];
  // With the rule at hand the policies have a section of their own.
  if (!detail.policyRule) {
    items.push({ term: 'Policy', value: policy.name ?? policy.id, hint: `Version ${policy.version}` });
  }
  if (detail.approverHint) items.push({ term: 'Who can approve', value: detail.approverHint });
  if (operation.state === 'HELD') {
    items.push({ term: 'Expires', value: <ExpiresIn at={operation.expiresAt} onExpired={refresh} /> });
  } else if (operation.state === 'APPROVED' && detail.mode === 'BY_REQUESTER') {
    items.push({ term: 'Complete before', value: <ExpiresIn at={operation.expiresAt} onExpired={refresh} /> });
  }
  if (operation.approverUsername) {
    items.push({
      term: operation.state === 'REJECTED' ? 'Rejected by' : 'Approved by',
      value: operation.approverUsername,
      hint: operation.decidedAt ? absoluteLabel(operation.decidedAt) : undefined,
    });
  }
  if (detail.decisionReason) items.push({ term: 'Decision reason', value: detail.decisionReason });
  if (operation.finishedAt) items.push({ term: 'Finished', value: absoluteLabel(operation.finishedAt) });
  return items;
}

/** Everything that happened to the request, oldest first. */
function Timeline({ detail, now }: Readonly<{ detail: HeldOperationDetail; now: number }>) {
  const events = [...detail.events].sort((a, b) => a.seq - b.seq);
  if (events.length === 0) return <Text size="sm">Nothing is recorded for this request yet.</Text>;
  return (
    <ol className={classes.timeline} aria-label="Timeline">
      {events.map((event) => (
        <li key={event.seq} className={classes.event}>
          <Text size="sm">
            <Text span fw="strong" size="sm">
              {eventWord(event)}
            </Text>{' '}
            by {event.actorUsername ?? 'Rahdar'}
          </Text>
          <Text size="sm" c="dimmed">
            <Ago at={event.at} now={now} />
          </Text>
          {event.detail ? (
            <Text size="sm" className={classes.eventDetail}>
              {event.detail}
            </Text>
          ) : null}
        </li>
      ))}
    </ol>
  );
}
