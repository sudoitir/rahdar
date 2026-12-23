import { useEffect, useRef } from 'react';
import { Button, Text } from '@mantine/core';
import { Link } from '@tanstack/react-router';

import { branding } from '../../branding.ts';
import { useCan } from '../../kernel/auth/useCan.ts';
import { EmptyState } from '../../ui/EmptyState.tsx';
import linkClasses from '../../ui/InlineLink.module.css';
import { ListGapNotice, type ListGap } from '../../ui/ListGapNotice.tsx';
import { PermissionGate } from '../../ui/PermissionGate.tsx';
import { permissionGate } from '../../ui/permissionGate.ts';
import { useCheckFeatures } from './api.ts';

/**
 * Above a list of a cluster: why it may be short, what to grant, and the check that has the brokers asked again. Mount
 * it whether or not there are gaps, so that it can say what a check ended with.
 */
export function ClusterListGaps({
  clusterId,
  gaps,
  empty = false,
}: Readonly<{
  clusterId: string;
  gaps: readonly ListGap[] | undefined;
  /** The list has no rows and no filter: what to grant is then the page's content, so it starts open. */
  empty?: boolean;
}>) {
  const check = useCheckFeatures(clusterId);
  const { can, loading } = useCan();
  const gate = permissionGate(can('cluster:write', clusterId), 'Change the connection', { loading });
  const short = (gaps?.length ?? 0) > 0;
  const closed = !short && check.isSuccess && check.data.answered;

  // The button that was pressed goes with the notice; the keyboard stays where the answer is.
  const answer = useRef<HTMLParagraphElement>(null);
  useEffect(() => {
    if (closed && document.activeElement === document.body) answer.current?.focus({ preventScroll: true });
  }, [closed]);

  if (closed) {
    return (
      <Text ref={answer} size="sm" w="fit-content" role="status" tabIndex={-1}>
        Checked. Nothing is known to be missing.
      </Text>
    );
  }
  if (!short) return null;

  let checked = '';
  if (check.isPending) checked = 'Reading the brokers…';
  else if (check.isError) checked = check.error.message;
  else if (check.isSuccess)
    checked = check.data.answered ? 'Checked. Nothing has changed.' : 'The brokers did not answer.';

  // The connection is not shown to a reader who may not see the cluster's settings.
  const settings = can('cluster:read', clusterId) ? (
    <Link to={`/clusters/${clusterId}/settings?tab=clusters-connection`} className={linkClasses.link}>
      Connection settings
    </Link>
  ) : null;
  return (
    <ListGapNotice
      gaps={gaps}
      open={empty}
      link={settings}
      action={
        <>
          <PermissionGate verdict={gate} what="checking again">
            <Button
              size="xs"
              variant="default"
              disabled={gate.kind === 'blocked'}
              // Not disabled while it runs: a disabled button drops the keyboard's place.
              aria-busy={check.isPending}
              onClick={() => {
                if (!check.isPending) check.mutate();
              }}
            >
              Check again
            </Button>
          </PermissionGate>
          {settings}
          <span role="status">{checked}</span>
        </>
      }
    />
  );
}

/** In place of the rows of a list that may be short: none that can be seen, which is not the same as none. */
export function ShortListEmpty({
  gaps,
  nouns,
  title,
  onClearFilters,
}: Readonly<{
  gaps: readonly ListGap[];
  /** What the list holds, mid-sentence: "topics". */
  nouns: string;
  /** Replaces the title, for a list that is also narrowed, by a filter or to the reader's teams. */
  title?: string;
  /** Offered where the page can clear the filter that narrows the list. */
  onClearFilters?: () => void;
}>) {
  const seen = gaps.some((gap) => gap.certain) ? `where ${branding.productName} could look` : 'this account may see';
  const words = {
    title: title ?? `No ${nouns} ${seen}`,
    description: gaps.some((gap) => gap.grant)
      ? 'There may be others. Grant the access above, then check again.'
      : 'There may be others.',
  };
  return onClearFilters ? (
    <EmptyState kind="filtered" {...words} onClearFilters={onClearFilters} />
  ) : (
    <EmptyState kind="empty" {...words} />
  );
}
