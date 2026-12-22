import { useMemo } from 'react';
import { Button, Group, Modal, Stack, Text } from '@mantine/core';

import { useCan } from '../../kernel/auth/useCan.ts';
import { useDisplayZone } from '../../kernel/time/timezone.ts';
import { EmptyState } from '../../ui/EmptyState.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { notify } from '../../ui/notify.ts';
import { PermissionGate } from '../../ui/PermissionGate.tsx';
import { permissionGate } from '../../ui/permissionGate.ts';
import { DataTable } from '../../ui/table/index.ts';
import { useJobRuns, useRunJob, type Job, type JobRun } from './api.ts';
import { runColumns } from './columns.ts';
import { jobName, jobProblem } from './words.ts';

const RUN = { verb: 'Run', past: 'Started', progressive: 'Starting' } as const;

const rowKey = (r: JobRun) => r.startedAt;

/** One job: why it needs a look, its last runs on any instance, and a run now. */
export function JobDialog({ job, onClose }: Readonly<{ job: Job | null; onClose: () => void }>) {
  return (
    <Modal
      opened={job !== null}
      onClose={onClose}
      size="lg"
      title={job ? jobName(job.id) : ''}
      closeButtonProps={{ 'aria-label': 'Close the job' }}
    >
      {job && <JobRuns key={job.id} job={job} />}
    </Modal>
  );
}

function JobRuns({ job }: Readonly<{ job: Job }>) {
  const zone = useDisplayZone();
  const { can, loading } = useCan();
  const shared = job.scope === 'INSTALLATION';
  const runs = useJobRuns(job.id);
  const run = useRunJob();
  // The zone is read from module state, so the columns are built again when it changes.
  // eslint-disable-next-line react-hooks/exhaustive-deps
  const columns = useMemo(() => runColumns(), [zone]);
  const verdict = permissionGate(can('settings:write'), 'Change settings', { loading, scope: 'installation' });
  const why = job.invalidSchedule ?? job.lastError;

  const start = () => {
    const subject = `job "${jobName(job.id)}"`;
    run.mutate(job.id, {
      onSuccess: () => notify.succeeded({ action: RUN, subject }),
      onError: (error) =>
        notify.settle(error, {
          action: RUN,
          subject,
          cause: error.message,
          next: 'Read its last run here, then try again.',
        }),
    });
  };

  return (
    <Stack gap="md">
      {why ? (
        <Text size="sm" role="status">
          {jobProblem(job)}: {why}
        </Text>
      ) : null}
      {shared ? (
        <DataTable
          variant="static"
          label="Last runs"
          storageKey="data-job-runs"
          columns={columns}
          data={runs.data ?? []}
          rowKey={rowKey}
          loading={runs.isLoading}
          error={runs.error ? <ErrorState error={runs.error} onRetry={() => void runs.refetch()} /> : undefined}
          empty={
            <EmptyState
              kind="empty"
              title="No run listed"
              description="A job that runs more often than every five minutes lists only failures."
            />
          }
        />
      ) : (
        <Text size="sm">It runs on every instance, so its runs are not listed and it cannot be started here.</Text>
      )}
      {shared ? (
        <Group justify="flex-end">
          <PermissionGate verdict={verdict} what={`running ${jobName(job.id)}`}>
            <Button onClick={start} loading={run.isPending} disabled={verdict.kind !== 'allowed'}>
              Run now
            </Button>
          </PermissionGate>
        </Group>
      ) : null}
    </Stack>
  );
}
