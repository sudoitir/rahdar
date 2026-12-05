import { Link } from '@tanstack/react-router';

import linkClasses from '../../ui/InlineLink.module.css';
import { absoluteLabel } from '../../kernel/time/time.ts';
import { StatusBadge } from '../../ui/StatusBadge.tsx';
import type { AnyTransferRun } from './api.ts';
import { runStateWords } from './words.ts';

/** The run's start time, as a real link, so each run is reachable from the keyboard. */
export function RunLink({ run, clusterId }: Readonly<{ run: AnyTransferRun; clusterId: string }>) {
  return (
    <Link to={`/clusters/${clusterId}/transfers/${run.id}`} className={linkClasses.link}>
      {absoluteLabel(run.startedAt ?? run.createdAt)}
    </Link>
  );
}

/** The run's outcome in words; colour only emphasises a run that went wrong or needs the operator. */
export function RunOutcome({ run }: Readonly<{ run: AnyTransferRun }>) {
  const { text, tone } = runStateWords(run);
  return <StatusBadge tone={tone}>{text}</StatusBadge>;
}
