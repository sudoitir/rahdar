import { StatusBadge } from '../../ui/StatusBadge.tsx';
import type { Job, TableView } from './api.ts';
import { jobProblem, outcomeWords } from './words.ts';

/** A table's state in words; only an unhealthy one is marked, so a healthy list stays quiet. */
export function TableState({ table }: Readonly<{ table: TableView }>) {
  return table.problems.length ? (
    <StatusBadge tone="warning">{`Unhealthy: ${table.problems.join('; ')}`}</StatusBadge>
  ) : (
    <StatusBadge>Healthy</StatusBadge>
  );
}

/** A job's state in words; only one that needs a look is marked. */
export function JobState({ job }: Readonly<{ job: Job }>) {
  const problem = jobProblem(job);
  return problem ? (
    <StatusBadge tone="warning">{problem}</StatusBadge>
  ) : (
    <StatusBadge>{outcomeWords(job.lastOutcome)}</StatusBadge>
  );
}
