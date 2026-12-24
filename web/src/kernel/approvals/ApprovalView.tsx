import { Button, Group, Text } from '@mantine/core';
import { Link } from '@tanstack/react-router';

import { EmptyState } from '../../ui/EmptyState.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { LoadingState } from '../../ui/LoadingState.tsx';
import { Notice } from '../../ui/Notice.tsx';
import { PageHeader } from '../../ui/PageHeader.tsx';
import { Section } from '../../ui/Section.tsx';
import { StatusBadge } from '../../ui/StatusBadge.tsx';
import { WithSide } from '../../ui/WithSide.tsx';
import { useCan } from '../auth/useCan.ts';
import { isOver, type OperationDetail } from '../operations/api.ts';
import { OperationOutcome, OperationSteps } from '../operations/OperationParts.tsx';
import { PutBack } from '../operations/PutBack.tsx';
import { STATE as RUN_STATE } from '../operations/words.ts';
import { useSlot } from '../slots.ts';
import { useDisplayZone } from '../time/timezone.ts';
import { isClosed, useHeldOperation, type HeldOperationDetail } from './api.ts';
import { CancelRequest } from './CancelRequest.tsx';
import { DecisionPanel } from './DecisionPanel.tsx';
import { GateNotices } from './GateNotices.tsx';
import { Asks, BulkRun, Change, Deciders, Progress, Technical } from './RequestParts.tsx';
import { bulkRunPath } from './requestText.ts';
import { STATE } from './words.ts';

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
  useDisplayZone();
  const waits = operation.state === 'HELD';
  const closed = isClosed(operation.state);
  const linked = (beyond?.state === 'PARTIAL' || beyond?.state === 'FAILED') && bulkRunPath(detail) !== null;
  const toRun = linked ? <BulkRun detail={detail} /> : undefined;

  return (
    <>
      <PageHeader
        title={operation.summary}
        meta={
          <Group gap="xs" wrap="wrap" aria-live="polite">
            <StatusBadge tone={state.tone}>{state.word}</StatusBadge>
          </Group>
        }
      />

      {waits ? <GateNotices /> : null}
      {detail.requesterLacksPermission && !isClosed(operation.state) ? (
        <Notice tone="warning" title="The requester lost the permission">
          {operation.requesterUsername} may no longer do this, so it is refused when it runs, even if it is approved.
        </Notice>
      ) : null}
      {beyond ? <OperationOutcome operation={beyond} action={toRun} /> : <Outcome detail={detail} />}

      <WithSide
        sideFirst={waits}
        sideLabel={waits && !detail.mine ? 'Decision' : 'Request'}
        side={
          <>
            <Asks detail={detail} refresh={refresh} />
            {waits && !detail.mine ? <Decision detail={detail} refresh={refresh} /> : null}
            {waits ? <Deciders detail={detail} /> : null}
            {waits && detail.mine && !detail.noApprover ? (
              <Text size="sm" c="dimmed">
                You are told in your inbox when it is decided.
              </Text>
            ) : null}
            {detail.canCancel ? (
              <div>
                <CancelRequest id={operation.id} summary={operation.summary} detail={detail} />
              </div>
            ) : null}
          </>
        }
      >
        {closed ? null : <Change detail={detail} />}
        <Section title="Progress">
          <Progress detail={detail} run={run} />
        </Section>
        {run?.wayBack && isOver(run.operation.state) ? (
          <Section title="Way back">
            <PutBack wayBack={run.wayBack} summary={operation.summary} />
          </Section>
        ) : null}
        {/* A single step says nothing that the progress and the outcome have not. */}
        {run && run.steps.length > 1 ? (
          <Section title="Steps">
            <OperationSteps steps={run.steps} />
          </Section>
        ) : null}
        {closed ? <Change detail={detail} closed linked={linked} /> : null}
        <Technical detail={detail} />
      </WithSide>
    </>
  );
}

/** The controls of an installed provider, then the product's own. */
function Decision({ detail, refresh }: Readonly<{ detail: HeldOperationDetail; refresh: () => void }>) {
  const provided = useSlot('approval.decision');
  return (
    <>
      {provided.map(({ id, Component }) => (
        <Component key={id} heldOperation={detail} refresh={refresh} />
      ))}
      <DecisionPanel detail={detail} refresh={refresh} />
    </>
  );
}

/**
 * What became of the request, first on the page, when there is more to say than the state and the progress do: why it
 * ended so, what it left behind, or what to do now.
 */
function Outcome({ detail }: Readonly<{ detail: HeldOperationDetail }>) {
  const { operation } = detail;
  const outcome = detail.outcomeDetail;
  switch (operation.state) {
    case 'HELD':
      return detail.noApprover ? <NobodyCanApprove reason={detail.noApprover} /> : null;
    case 'APPROVED':
      return detail.mode === 'BY_REQUESTER' && detail.mine ? (
        <Notice tone="info" title="Complete it yourself">
          Submit the same operation again before the time is up. Only you are shown its result.
        </Notice>
      ) : null;
    case 'SUCCEEDED':
      return outcome ? (
        <Notice tone="neutral" title="Done">
          {outcome}
        </Notice>
      ) : null;
    case 'FAILED':
      return (
        <Notice tone="danger" title="It did not complete">
          {outcome ?? 'It ran and failed.'} Check the target, then request it again if it is still needed.
        </Notice>
      );
    case 'REFUSED':
      return (
        <Notice tone="danger" title="Nothing was changed">
          {outcome ?? 'It was checked again before it ran, and refused.'}
        </Notice>
      );
    case 'OUTCOME_UNKNOWN':
      return (
        <Notice tone="warning" title="Check the target">
          {outcome ? `${outcome} ` : ''}It may or may not have taken effect, and it is never run again by itself.
          Requesting it again could do it twice.
        </Notice>
      );
    case 'REJECTED':
      return detail.decisionReason ? (
        <Notice tone="neutral" title="The approver's reason">
          “{detail.decisionReason}”
        </Notice>
      ) : null;
    case 'EXPIRED':
      return (
        <Notice tone="neutral" title="Nobody decided in time">
          Request it again if it is still needed.
        </Notice>
      );
    default:
      return null;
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
