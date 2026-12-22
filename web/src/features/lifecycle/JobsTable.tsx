import { useMemo, useState } from 'react';
import { Stack } from '@mantine/core';

import { useDisplayZone } from '../../kernel/time/timezone.ts';
import { EmptyState } from '../../ui/EmptyState.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { DataTable } from '../../ui/table/index.ts';
import { useJobs, type Job } from './api.ts';
import { jobsColumns } from './columns.ts';
import { JobDialog } from './JobDialog.tsx';
import { jobProblem } from './words.ts';

const rowKey = (j: Job) => j.id;

/** Every background job, the ones that need a look first; a row opens its runs and starts one. */
export function JobsTable() {
  const zone = useDisplayZone();
  const jobs = useJobs();
  const [open, setOpen] = useState<string | null>(null);
  const columns = useMemo(() => jobsColumns(zone), [zone]);
  const rows = useMemo(
    () => [...(jobs.data ?? [])].sort((a, b) => Number(jobProblem(b) !== null) - Number(jobProblem(a) !== null)),
    [jobs.data],
  );

  return (
    <Stack gap="sm">
      <DataTable
        label="Jobs"
        storageKey="data-jobs"
        height={{ maxRows: 14 }}
        columns={columns}
        data={rows}
        rowKey={rowKey}
        loading={jobs.isLoading}
        error={jobs.error ? <ErrorState error={jobs.error} onRetry={() => void jobs.refetch()} /> : undefined}
        onRowClick={(j) => setOpen(j.id)}
        empty={
          <EmptyState
            kind="empty"
            title="No background jobs"
            description="Jobs appear here once Rahdar has finished starting."
          />
        }
      />
      <JobDialog job={rows.find((j) => j.id === open) ?? null} onClose={() => setOpen(null)} />
    </Stack>
  );
}
