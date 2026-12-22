import { useState } from 'react';
import { Button, Group, Progress, Text } from '@mantine/core';
import { Link } from '@tanstack/react-router';

import { useClusters } from '../clusters/index.ts';
import { useCan } from '../../kernel/auth/useCan.ts';
import { nameOf } from '../../kernel/api/resourceId.ts';
import { absoluteLabel } from '../../kernel/time/time.ts';
import { PermissionGate } from '../../ui/PermissionGate.tsx';
import { permissionGate, type GateVerdict } from '../../ui/permissionGate.ts';
import { ConfirmDialog } from '../../ui/ConfirmDialog.tsx';
import { EmptyState } from '../../ui/EmptyState.tsx';
import { DescriptionList } from '../../ui/DescriptionList.tsx';
import linkClasses from '../../ui/InlineLink.module.css';
import { Notice } from '../../ui/Notice.tsx';
import { notify, type ActionVerb } from '../../ui/notify.ts';
import { Page } from '../../ui/Page.tsx';
import { PageHeader } from '../../ui/PageHeader.tsx';
import { Section } from '../../ui/Section.tsx';
import { Stat } from '../../ui/Stat.tsx';
import { DataTable, type Column } from '../../ui/table/index.ts';
import { useTransferCommand, type LogProgress, type LogTransferRunView as Run } from './api.ts';
import classes from './TransferRunView.module.css';
import { logStateWords, LOG_ACTIVE, PURPOSE, plural, RESOLUTION_BASIS, toneColor } from './words.ts';
import { formatNumber } from '../../ui/number.ts';

const STOP: ActionVerb = { verb: 'Stop', past: 'Stopped', progressive: 'Stopping' };
const RESUME: ActionVerb = { verb: 'Resume', past: 'Resumed', progressive: 'Resuming' };

const n = formatNumber;

/** The state as a sentence that says where the records are and what the operator can do next. */
function sentence(run: Run): string {
  switch (run.state) {
    case 'PREVIEWED':
      return 'Previewed, never started. Nothing has been written to the target.';
    case 'RUNNING':
      return `Running. ${plural(run.copied, 'record')} copied so far.`;
    case 'DONE':
      return `Done. ${plural(run.copied, 'record')} copied, and the target keeps them.`;
    case 'PARTIAL':
      return `Finished, but ${plural(run.missing, 'selected record')} were gone before they were read (retention or compaction removed them). The ${plural(run.copied, 'record')} that were there are copied.`;
    case 'STOPPED':
      return `Stopped. ${plural(run.copied, 'record')} are copied and stay on the target.${run.resumable ? ' Resume continues from the last batch the target acknowledged.' : ''}`;
    case 'INTERRUPTED':
      return `Interrupted before it finished. ${plural(run.copied, 'record')} are copied.${run.resumable ? ' Resume continues from the last batch the target acknowledged.' : ''}`;
    case 'FAILED':
      return `Failed. ${plural(run.copied, 'record')} were copied before it stopped.`;
    default:
      return `${logStateWords(run.state).text}.`;
  }
}

/** The partitions' columns: how far each has got, what was gone, what may be duplicated, and where the target ends. */
const PARTITION_COLUMNS: Column<LogProgress>[] = [
  { id: 'partition', header: 'Partition', accessor: (p) => p.partition, kind: 'number', priority: 'essential' },
  {
    id: 'position',
    header: 'Position',
    accessor: (p) => `next offset ${n(p.next)} of ${n(p.until)}`,
    description: 'The next offset to read, of the end offset frozen at preview',
    kind: 'text',
    priority: 'essential',
  },
  { id: 'copied', header: 'Copied', accessor: (p) => p.copied, kind: 'number', priority: 'high' },
  { id: 'missing', header: 'Gone before read', accessor: (p) => p.missing, kind: 'number', priority: 'high' },
  {
    id: 'inDoubt',
    header: 'In doubt',
    accessor: (p) => (p.inDoubtUntil == null ? 'None' : `up to offset ${n(p.inDoubtUntil)}`),
    description: 'A batch the target may or may not have taken when the run stopped',
    kind: 'text',
    priority: 'high',
  },
  {
    id: 'target',
    header: 'Target end',
    accessor: (p) =>
      `${p.targetEndBefore == null ? 'unknown' : n(p.targetEndBefore)} before, ${p.targetEndAfter == null ? 'not yet' : n(p.targetEndAfter)} after`,
    kind: 'text',
    priority: 'low',
  },
];

/** Whether Stop or Resume is allowed: the source is read and the target is written, on clusters the caller sees. */
function commandGate(
  run: Run,
  canAnywhere: (permission: string, clusterId: string) => boolean,
  loading: boolean,
): GateVerdict {
  const read = permissionGate(canAnywhere('message:read', run.source.clusterId), 'Browse messages', { loading });
  if (read.kind === 'blocked') return read;
  return permissionGate(canAnywhere('message:produce', run.target.clusterId), 'Produce messages', { loading });
}

/** Selected, copied, gone and in doubt, as figures. A selection of unknown size says so. */
function Figures({ run }: Readonly<{ run: Run }>) {
  return (
    <fieldset className={classes.strip} aria-label="Copy figures">
      <div className={classes.stage}>
        <Stat
          label="Selected"
          value={run.estimate == null ? null : n(run.estimate)}
          unavailableReason="The selection's size was not known at preview."
        />
      </div>
      <div className={classes.stage}>
        <Stat label="Copied" value={n(run.copied)} />
      </div>
      <div className={classes.stage} data-tone={run.missing > 0 ? 'warning' : undefined}>
        <Stat label="Gone before read" value={n(run.missing)} />
      </div>
      <div className={classes.stage} data-tone={run.inDoubt > 0 ? 'warning' : undefined}>
        <Stat label="In doubt" value={n(run.inDoubt)} />
      </div>
    </fieldset>
  );
}

function CopiedProgress({ run, tone }: Readonly<{ run: Run; tone: string | undefined }>) {
  if (run.estimate == null) {
    return (
      <Text size="sm">How far along this is cannot be shown: the selection&rsquo;s size was not known at preview.</Text>
    );
  }
  return (
    <Progress
      aria-label="Records copied"
      value={run.estimate === 0 ? 100 : Math.min(100, ((run.copied + run.missing) / run.estimate) * 100)}
      color={tone}
    />
  );
}

/** What the run reads and where each record goes, in the words the preview used. */
function Route({ run, clusterName }: Readonly<{ run: Run; clusterName: (id: string) => string }>) {
  return (
    <DescriptionList
      label="Where the records go"
      items={[
        { term: 'From', value: `${nameOf(run.source.topic ?? '')} (${clusterName(run.source.clusterId)})` },
        ...run.targets.map((t) => ({
          // A re-drive may send records to one topic on two bases; the basis tells the two rows apart.
          term: `To ${nameOf(t.topic)} (${clusterName(run.target.clusterId)})${
            run.purpose === 'REDRIVE' ? ` · ${RESOLUTION_BASIS[t.resolution ?? 'MAPPING']}` : ''
          }`,
          value: plural(t.count, 'record'),
        })),
        ...(run.unresolved > 0
          ? [
              {
                term: 'Not sent',
                value: plural(run.unresolved, 'record'),
                hint: 'Their origin topic could not be resolved, so they stay where they are',
              },
            ]
          : []),
        { term: 'Partitions', value: run.partitionRuleWords },
      ]}
    />
  );
}

/** Stopping is safe: the batch in flight finishes and nothing already copied is lost. */
function StopDialog({
  opened,
  pending,
  onClose,
  onStop,
}: Readonly<{ opened: boolean; pending: boolean; onClose: () => void; onStop: () => void }>) {
  return (
    <ConfirmDialog
      opened={opened}
      onClose={onClose}
      title="Stop this copy?"
      consequence="The batch in flight finishes, then the run stops. Records already copied stay on the target, and the run can be resumed from the last batch the target acknowledged."
      confirmLabel="Stop"
      pending={pending}
      onConfirm={onStop}
    />
  );
}

/** The commands the state allows. A copy on a log cannot be returned, and the control says why instead of vanishing. */
function RunActions({
  run,
  gate,
  stopping,
  resuming,
  onStop,
  onResume,
}: Readonly<{
  run: Run;
  gate: GateVerdict;
  stopping: boolean;
  resuming: boolean;
  onStop: () => void;
  onResume: () => void;
}>) {
  const active = LOG_ACTIVE.has(run.state);
  const returnVerdict: GateVerdict = {
    kind: 'blocked',
    reason: run.returnableReason ?? 'A copy on a log cannot be returned: the target keeps its records.',
  };
  return (
    <Group gap="sm">
      {active ? (
        <PermissionGate verdict={gate} what="stopping this copy">
          <Button size="xs" variant="default" loading={stopping} disabled={gate.kind === 'blocked'} onClick={onStop}>
            Stop
          </Button>
        </PermissionGate>
      ) : null}
      {run.resumable && !active ? (
        <PermissionGate verdict={gate} what="resuming this copy">
          <Button size="xs" loading={resuming} disabled={gate.kind === 'blocked'} onClick={onResume}>
            Resume
          </Button>
        </PermissionGate>
      ) : null}
      {run.returnable ? null : (
        <PermissionGate verdict={returnVerdict} what="returning this copy">
          <Button size="xs" variant="default" disabled>
            Return
          </Button>
        </PermissionGate>
      )}
    </Group>
  );
}

/**
 * One copy of a log's records at its own address: the state in words, a row per partition, the batch that may
 * be duplicated if the run stopped mid-flight, and the commands the state allows. A log has no staging, so
 * nothing is returned: that control stays, disabled, with its reason. Kept live by the `transfer` stream topic.
 */
export function TransferRunLog({ clusterId, run }: Readonly<{ clusterId: string; run: Run }>) {
  const clusters = useClusters();
  const stop = useTransferCommand(clusterId, run.id, 'stop');
  const resume = useTransferCommand(clusterId, run.id, 'resume');
  const { canAnywhere, loading } = useCan();
  const [stopOpen, setStopOpen] = useState(false);

  const state = logStateWords(run.state);
  const clusterName = (id: string) => clusters.data?.find((c) => c.id === id)?.name ?? 'another cluster';
  const count = run.estimate == null ? 'records' : plural(run.estimate, 'record');
  const gate = commandGate(run, canAnywhere, loading);

  // The toast carries the outcome: pending while it runs, then done, or why it did not and what to do.
  const command = (mutation: ReturnType<typeof useTransferCommand>, action: ActionVerb, then?: () => void) => {
    const subject = 'this copy';
    const pendingId = notify.pending({ action, subject });
    mutation.mutate(undefined, {
      onSuccess: () => notify.succeeded({ action, subject, pendingId }),
      onError: (error) =>
        notify.settle(error, {
          action,
          subject,
          pendingId,
          cause: error.message,
          next: 'The run is as shown on this page; nothing further was done.',
        }),
      onSettled: then,
    });
  };

  return (
    <Page>
      <PageHeader
        title={`${PURPOSE[run.purpose]} ${count}`}
        meta={
          <Link to={`/clusters/${clusterId}/transfers`} className={linkClasses.link}>
            All transfers
          </Link>
        }
        description={
          <>
            <div>
              From {nameOf(run.source.topic ?? '')} on {clusterName(run.source.clusterId)}
              {run.target.topic ? ` to ${nameOf(run.target.topic)}` : " to each record's origin topic"} on{' '}
              {clusterName(run.target.clusterId)}.
            </div>
            <div>
              {run.username ? `By ${run.username}, ` : ''}
              {run.startedAt ? `started ${absoluteLabel(run.startedAt)}` : `previewed ${absoluteLabel(run.createdAt)}`}
            </div>
          </>
        }
        actions={
          <RunActions
            run={run}
            gate={gate}
            stopping={stop.isPending}
            resuming={resume.isPending}
            onStop={() => setStopOpen(true)}
            onResume={() => command(resume, RESUME)}
          />
        }
      />

      <Section title="State">
        {/* Only the state is announced; the figures change every batch and would drown it out. */}
        <div role="status" aria-live="polite" aria-label="Copy state">
          <Text size="sm" fw="strong" c={toneColor(state.tone)}>
            {sentence(run)}
          </Text>
        </div>
        {run.inDoubt > 0 ? (
          <Notice tone="warning" title="Possibly duplicated">
            Up to {plural(run.inDoubt, 'record')} may be on the target twice: a batch was in flight when the run
            stopped, and nobody can tell whether the target took it. Resuming sends that batch again.
          </Notice>
        ) : null}
        {run.lastError ? <Text size="sm">{run.lastError}</Text> : null}
        <Figures run={run} />
        <CopiedProgress run={run} tone={toneColor(state.tone)} />
      </Section>

      <Section title="Partitions">
        <DataTable
          variant="static"
          label="Partitions of this copy"
          storageKey="transfer.log-partitions"
          columns={PARTITION_COLUMNS}
          data={run.progress}
          rowKey={(p) => String(p.partition)}
          height={{ maxRows: Math.min(Math.max(run.progress.length, 1), 12) }}
          empty={
            <EmptyState
              kind="empty"
              title="No partition to copy"
              description="The selection froze with no records on any partition, so there is nothing to copy."
            />
          }
        />
      </Section>

      <Section title="Where the records go">
        <Route run={run} clusterName={clusterName} />
      </Section>

      <StopDialog
        opened={stopOpen}
        pending={stop.isPending}
        onClose={() => setStopOpen(false)}
        onStop={() => command(stop, STOP, () => setStopOpen(false))}
      />
    </Page>
  );
}
