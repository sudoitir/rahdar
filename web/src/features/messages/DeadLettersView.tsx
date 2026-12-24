import { useMemo, useState } from 'react';
import { Button, Stack } from '@mantine/core';
import { IconArrowBackUp, IconListDetails } from '@tabler/icons-react';
import { Link, useNavigate, useParams, useSearch } from '@tanstack/react-router';

import { useActionHost } from '../../kernel/actions/hostContext.ts';
import type { ListGap } from '../../kernel/api/paging.ts';
import { useClusterSystem } from '../../kernel/shell/useClusterSystem.ts';
import { ActionMenuItem } from '../../ui/ActionMenuItem.tsx';
import { DescriptionList } from '../../ui/DescriptionList.tsx';
import { DetailHead } from '../../ui/DetailHead.tsx';
import { EmptyState } from '../../ui/EmptyState.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { Page } from '../../ui/Page.tsx';
import { PageHeader } from '../../ui/PageHeader.tsx';
import { Section } from '../../ui/Section.tsx';
import { Split } from '../../ui/Split.tsx';
import { DataTable, focusList } from '../../ui/table/index.ts';
import { ClusterListGaps, ShortListEmpty } from '../clusters/index.ts';
import { useDeadLetters, type DeadLetterSubscription } from './api.ts';
import { BulkActionPreview } from './BulkActionPreview.tsx';
import { deadLetterColumns, deadLetterDepth, purposeWords, type DeadLetterRow } from './columns.ts';
import type { DeadLettersSearch } from './feature.ts';
import { useActionGate } from './gates.ts';
import { DeadLettersKafka } from './DeadLettersKafka.tsx';
import { messageCount } from './outcomes.ts';
import { formatNumber } from '../../ui/number.ts';
import { PaneMenu } from '../resources/index.ts';

const LIST = 'Dead-letter subscriptions';

const rowKey = (r: DeadLetterRow) => `${r.destination}/${r.subscription.name}`;

/** "Replay all…" on a subscription's row: every message back to the subscription it came from, through the shared preview. */
function ReplayItem({
  clusterId,
  kindId,
  onReplay,
}: Readonly<{ clusterId: string; kindId: string; onReplay: () => void }>) {
  const host = useActionHost();
  const gate = useActionGate(clusterId, 'retry', kindId);
  if (!gate) return null;
  return (
    <ActionMenuItem
      label="Replay all…"
      icon={<IconArrowBackUp size="1rem" aria-hidden />}
      verdict={gate}
      onExplain={(verdict) => host.explain(verdict, 'replaying this subscription')}
      onSelect={onReplay}
    />
  );
}

/** The open subscription beside the list: where its messages came from, and how many each node holds. */
function DeadLetterPane({
  clusterId,
  row: { subscription: held, destination, kind },
  onReplay,
  onClose,
}: Readonly<{ clusterId: string; row: DeadLetterRow; onReplay: () => void; onClose: () => void }>) {
  const depth = deadLetterDepth(held);
  return (
    <>
      <DetailHead
        title={held.name}
        closeLabel={`Close ${held.name}`}
        onClose={onClose}
        actions={
          <>
            <Button
              size="xs"
              variant="default"
              component={Link}
              to={`/clusters/${clusterId}/subscriptions/${encodeURIComponent(held.name)}/messages`}
            >
              Browse messages
            </Button>
            <PaneMenu name={held.name} onHold={() => {}}>
              <ReplayItem clusterId={clusterId} kindId={held.kind} onReplay={onReplay} />
            </PaneMenu>
          </>
        }
      />
      <Stack gap="var(--as-space-group)">
        <DescriptionList
          label="Dead-letter subscription"
          aligned
          items={[
            { term: 'Messages', value: typeof depth === 'number' ? formatNumber(depth) : depth },
            { term: 'Destination', value: destination },
            { term: 'Purpose', value: purposeWords(kind) },
          ]}
        />
        <Section headingLevel={3} title="On each node">
          <DescriptionList
            label="Messages on each node"
            aligned
            items={held.perNode.map((n) => ({
              term: n.nodeName,
              value: n.depth == null ? 'Unknown' : messageCount(n.depth),
            }))}
          />
        </Section>
      </Stack>
    </>
  );
}

/** Why the grid has no rows: the broker's settings could not be read, or nothing is dead-lettered. */
function DeadLettersEmpty({
  gaps,
  destinations,
  available,
}: Readonly<{ gaps: readonly ListGap[]; destinations: string[]; available: boolean }>) {
  if (!available) {
    return (
      <EmptyState
        kind="empty"
        title="Dead-letter configuration unavailable"
        description={
          <>
            Rahdar could not read this broker's destination settings, so it will not guess which subscriptions are
            dead-letter subscriptions from their names. Grant the connection management-read access, or check{' '}
            <code>getDestinationSettingsAsJSON</code> is permitted, then reload.
          </>
        }
      />
    );
  }
  if (gaps.length > 0) return <ShortListEmpty gaps={gaps} nouns="dead-lettered messages" />;
  return (
    <EmptyState
      kind="empty"
      title="No dead-lettered messages"
      description={
        <>
          {destinations.length > 0 ? (
            <>
              The broker's dead-letter destination is <code>{destinations.join(', ')}</code>, but no subscription on it
              currently holds messages.
            </>
          ) : (
            <>The broker names no dead-letter or expiry destination, so nothing is dead-lettered.</>
          )}{' '}
          A message lands there when a consumer keeps rejecting it or it expires.
        </>
      }
    />
  );
}

/**
 * Dead-letter / expiry management (ADR-0021, D8). Destinations come from the broker's own settings —
 * when that read fails the view says exactly that and infers nothing. "Replay all" runs a by-selector
 * RETRY through the shared preview + cap gate. The grid is virtualised, so a cluster with hundreds
 * of dead-lettered subscriptions needs no paging.
 */
function SubscriptionDeadLetters({ clusterId }: Readonly<{ clusterId: string }>) {
  const dlq = useDeadLetters(clusterId);
  const [replay, setReplay] = useState<DeadLetterSubscription | null>(null);
  const search = useSearch({ strict: false }) as DeadLettersSearch;
  const navigate = useNavigate();
  const setOpen = (open: string | undefined, replace = false) =>
    void navigate({ to: '.', replace, search: (prev: Record<string, unknown>) => ({ ...prev, open }) });
  const close = () => {
    focusList(LIST);
    setOpen(undefined);
  };
  const columns = useMemo(() => deadLetterColumns(clusterId), [clusterId]);

  const destinations = dlq.data?.destinations;
  const gaps = dlq.data?.gaps ?? [];
  // Flattened so each row is a subscription rather than a destination: one destination can hold hundreds.
  const rows = useMemo<DeadLetterRow[]>(
    () =>
      (destinations ?? []).flatMap((a) =>
        a.subscriptions.map((subscription) => ({ destination: a.name, kind: a.purpose, subscription })),
      ),
    [destinations],
  );

  const open = rows.find((r) => rowKey(r) === search.open);
  // Named by a link, or replayed while it was open: it is no longer in the list, which is worth saying.
  const gone = search.open !== undefined && !open && dlq.isSuccess;
  let pane = null;
  if (open) {
    pane = (
      <DeadLetterPane
        key={rowKey(open)}
        clusterId={clusterId}
        row={open}
        onReplay={() => setReplay(open.subscription)}
        onClose={close}
      />
    );
  } else if (gone) {
    pane = (
      <>
        <DetailHead title={search.open ?? ''} closeLabel="Close the subscription" onClose={close} />
        <EmptyState
          kind="empty"
          title="Not in this list now"
          description="It holds no dead-lettered messages, or no node that answered has it."
        />
      </>
    );
  }

  return (
    <Page fill>
      <PageHeader
        title="Dead letters"
        description="Subscriptions that hold messages the broker gave up on or let expire."
      />

      <ClusterListGaps clusterId={clusterId} gaps={gaps} empty={dlq.isSuccess && rows.length === 0} />
      <Split
        detailLabel="The open subscription"
        onClose={close}
        detail={pane}
        list={
          <DataTable
            label={LIST}
            openKey={open && rowKey(open)}
            storageKey="dead-letters"
            height="fill"
            columns={columns}
            data={rows}
            rowKey={rowKey}
            loading={dlq.isPending}
            error={dlq.isError ? <ErrorState error={dlq.error} onRetry={() => void dlq.refetch()} /> : undefined}
            onRowClick={(r) => setOpen(rowKey(r))}
            onFollow={(r) => setOpen(rowKey(r), true)}
            rowMenu={{
              label: (r) => `dead-letter subscription ${r.subscription.name}`,
              render: (r) => (
                <>
                  <ActionMenuItem
                    label="Per-node breakdown"
                    icon={<IconListDetails size="1rem" aria-hidden />}
                    onSelect={() => setOpen(rowKey(r))}
                  />
                  <ReplayItem
                    clusterId={clusterId}
                    kindId={r.subscription.kind}
                    onReplay={() => setReplay(r.subscription)}
                  />
                </>
              ),
            }}
            empty={
              <DeadLettersEmpty
                gaps={gaps}
                destinations={(destinations ?? []).map((a) => a.name)}
                available={dlq.data?.settingsAvailable ?? true}
              />
            }
          />
        }
      />

      {replay ? (
        <BulkActionPreview
          clusterId={clusterId}
          subscriptionName={replay.name}
          action="retry"
          opened={replay !== null}
          onClose={() => setReplay(null)}
        />
      ) : null}
    </Page>
  );
}

/**
 * The dead-letter view of whichever system the cluster runs: Artemis lists the subscriptions on its dead-letter and
 * expiry destinations, Kafka lists dead-letter topics, which are logs (ADR-0242).
 */
export function DeadLettersView() {
  const { clusterId } = useParams({ strict: false }) as { clusterId: string };
  return useClusterSystem(clusterId) === 'kafka' ? (
    <DeadLettersKafka clusterId={clusterId} />
  ) : (
    <SubscriptionDeadLetters clusterId={clusterId} />
  );
}
