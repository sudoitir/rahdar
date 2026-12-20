import { useEffect, useId, useMemo, useRef, useState } from 'react';
import { Button, Collapse, useMantineTheme } from '@mantine/core';
import { IconChevronDown } from '@tabler/icons-react';

import { useCan } from '../../kernel/auth/useCan.ts';
import { absoluteLabel } from '../../kernel/time/time.ts';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { notify } from '../../ui/notify.ts';
import { PermissionGate } from '../../ui/PermissionGate.tsx';
import { permissionGate } from '../../ui/permissionGate.ts';
import { DataTable, type Column } from '../../ui/table/index.ts';
import { useDeadLetterExclusions, useIncludeDeadLetter, type DeadLetterExclusion } from './api.ts';
import classes from './ExcludedTopics.module.css';

const INCLUDE = { verb: 'Include', past: 'Included', progressive: 'Including' } as const;

const rowKey = (e: DeadLetterExclusion) => e.topic;

/** Include again, at once: it undoes a reversible statement, so it asks nothing first. */
function IncludeAgain({ clusterId, exclusion }: Readonly<{ clusterId: string; exclusion: DeadLetterExclusion }>) {
  const { canAnywhere, loading } = useCan();
  const include = useIncludeDeadLetter(clusterId);
  const gate = permissionGate(canAnywhere('dead-letter:manage', clusterId), 'Manage dead letters', { loading });
  const act = () => {
    if (include.isPending) return;
    const subject = `topic ${exclusion.name}`;
    const pendingId = notify.pending({ action: INCLUDE, subject });
    include.mutate(exclusion.topic, {
      onSuccess: () => notify.succeeded({ action: INCLUDE, subject, pendingId }),
      onError: (error) =>
        notify.settle(error, {
          action: INCLUDE,
          subject,
          pendingId,
          cause: error.message,
          next: 'It stays excluded; try again.',
        }),
    });
  };
  return (
    <PermissionGate verdict={gate} what={`including ${exclusion.name} again`}>
      <Button
        size="compact-xs"
        variant="default"
        loading={include.isPending}
        disabled={gate.kind === 'blocked'}
        aria-label={`Include ${exclusion.name} again`}
        onClick={act}
      >
        Include again
      </Button>
    </PermissionGate>
  );
}

function excludedColumns(clusterId: string): Column<DeadLetterExclusion>[] {
  return [
    { id: 'topic', header: 'Topic', accessor: (e) => e.name, kind: 'identifier', priority: 'essential' },
    { id: 'by', header: 'Excluded by', accessor: (e) => e.createdBy, kind: 'text', priority: 'high' },
    { id: 'at', header: 'Excluded', accessor: (e) => absoluteLabel(e.createdAt), kind: 'time', priority: 'high' },
    {
      id: 'actions',
      header: 'Actions',
      accessor: () => 'Include again',
      cell: (e) => <IncludeAgain clusterId={clusterId} exclusion={e} />,
      kind: 'status',
      min: 16,
      priority: 'essential',
    },
  ];
}

/**
 * The topics an operator hid from the dead letters, behind a disclosure that is there only while there are some. It
 * takes focus when `focusAt` changes (an exclusion just made: the row the dialog opened from is gone).
 */
export function ExcludedTopics({
  clusterId,
  count,
  focusAt,
}: Readonly<{ clusterId: string; count: number; focusAt: number }>) {
  const motion = useMantineTheme().other.motion as { base: number };
  const [open, setOpen] = useState(false);
  const button = useRef<HTMLButtonElement>(null);
  const handled = useRef(0);
  const panelId = useId();
  const exclusions = useDeadLetterExclusions(clusterId, open);
  const columns = useMemo(() => excludedColumns(clusterId), [clusterId]);
  const visible = count > 0;

  // The disclosure may not exist yet when the exclusion succeeds; it takes focus once it does.
  useEffect(() => {
    if (focusAt === handled.current || !visible || !button.current) return;
    handled.current = focusAt;
    button.current.focus();
  }, [focusAt, visible]);

  if (!visible) return null;
  return (
    <div className={classes.root}>
      <Button
        ref={button}
        className={classes.toggle}
        variant="subtle"
        size="xs"
        aria-expanded={open}
        aria-controls={panelId}
        rightSection={<IconChevronDown size="0.875rem" className={classes.chevron} aria-hidden />}
        onClick={() => setOpen((o) => !o)}
      >
        Excluded topics ({count})
      </Button>
      <Collapse
        expanded={open}
        id={panelId}
        transitionDuration={motion.base}
        transitionTimingFunction="var(--as-ease-out)"
      >
        <DataTable
          variant="static"
          label="Excluded topics"
          columns={columns}
          data={exclusions.data ?? []}
          rowKey={rowKey}
          loading={exclusions.isPending && open}
          error={
            exclusions.isError ? (
              <ErrorState error={exclusions.error} variant="inline" onRetry={() => void exclusions.refetch()} />
            ) : undefined
          }
          empty={null}
        />
      </Collapse>
    </div>
  );
}
