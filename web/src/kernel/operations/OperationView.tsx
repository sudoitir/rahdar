import { Button, Code, Group, Text } from '@mantine/core';
import { Link, useParams } from '@tanstack/react-router';

import { branding } from '../../branding.ts';
import { DescriptionList, type DescriptionItem } from '../../ui/DescriptionList.tsx';
import { EmptyState } from '../../ui/EmptyState.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { LoadingState } from '../../ui/LoadingState.tsx';
import { Page } from '../../ui/Page.tsx';
import { PageHeader } from '../../ui/PageHeader.tsx';
import { Section } from '../../ui/Section.tsx';
import { Stat } from '../../ui/Stat.tsx';
import { StatusBadge } from '../../ui/StatusBadge.tsx';
import classes from '../approvals/Approvals.module.css';
import { ApprovalRequest } from '../approvals/ApprovalView.tsx';
import { ChangeRows } from '../approvals/ChangeRows.tsx';
import { ClusterName } from '../approvals/ClusterName.tsx';
import views from '../shell/Views.module.css';
import { Ago } from '../time/Ago.tsx';
import { absoluteLabel, useServerNow } from '../time/time.ts';
import { useDisplayZone } from '../time/timezone.ts';
import { isOver, useOperation, type OperationDetail } from './api.ts';
import { OperationOutcome, OperationSteps } from './OperationParts.tsx';
import { PutBack } from './PutBack.tsx';
import { STATE, tookLabel, whereFrom, who } from './words.ts';
import { formatNumber } from '../../ui/number.ts';

/**
 * One operation, from request to result: what it changes, who made it, how it ended and each step it took. One that was
 * held for approval is read and decided here too, so the requester and the approver look at the same page.
 */
export function OperationView() {
  const { id } = useParams({ strict: false }) as { id: string };
  const operation = useOperation(id);

  let body;
  if (operation.isPending) {
    body = <LoadingState label="Loading the operation" blockSize="24rem" />;
  } else if (operation.isError && operation.error.status === 404) {
    body = (
      <>
        <PageHeader title="Operation not found" />
        <EmptyState
          kind="empty"
          title="This operation does not exist or you cannot see it"
          description="You see your own operations, and others' on clusters you can read."
          action={
            <Button component={Link} to="/operations" variant="default" size="xs">
              Go to operations
            </Button>
          }
        />
      </>
    );
  } else if (operation.isError) {
    body = (
      <>
        <PageHeader title="Operation" />
        <ErrorState error={operation.error} onRetry={() => void operation.refetch()} />
      </>
    );
  } else if (operation.data.operation.held) {
    body = <ApprovalRequest id={id} run={operation.data} />;
  } else {
    body = <Operation detail={operation.data} />;
  }

  return (
    <div className={views.page}>
      <div className={classes.column}>
        <Page>{body}</Page>
      </div>
    </div>
  );
}

function Operation({ detail }: Readonly<{ detail: OperationDetail }>) {
  const { operation } = detail;
  const state = STATE[operation.state];
  const now = useServerNow(30_000);
  useDisplayZone();
  const over = isOver(operation.state);

  return (
    <>
      <PageHeader
        title={operation.summary}
        meta={
          <Group gap="xs" wrap="wrap" aria-live="polite">
            <StatusBadge tone={state.tone}>{state.word}</StatusBadge>
            <Text size="sm" c="dimmed">
              {who(operation, branding.productName)}, <Ago at={operation.askedAt} now={now} />
            </Text>
          </Group>
        }
      />
      <OperationOutcome operation={operation} />
      <Section title={over ? 'What it changed' : 'What it changes'}>
        <ChangeRows display={detail.display} clusterId={operation.clusterId} />
        {over ? (
          <Stat
            label="Affected"
            value={operation.affected == null ? null : formatNumber(operation.affected)}
            unavailableLabel="Not reported"
          />
        ) : null}
      </Section>
      <Section title="Details">
        <DescriptionList items={facts(detail)} />
      </Section>
      {over && detail.wayBack ? (
        <Section title="Way back">
          <PutBack wayBack={detail.wayBack} summary={operation.summary} />
        </Section>
      ) : null}
      {detail.steps.length > 0 ? (
        <Section title="Steps">
          <OperationSteps steps={detail.steps} />
        </Section>
      ) : null}
    </>
  );
}

function facts({ operation, typeVersion, policy, bypassed }: OperationDetail): DescriptionItem[] {
  const items: DescriptionItem[] = [];
  if (operation.clusterId) items.push({ term: 'Cluster', value: <ClusterName id={operation.clusterId} /> });
  items.push(
    { term: 'By', value: who(operation, branding.productName) },
    { term: 'From', value: whereFrom(operation) },
    { term: 'Started', value: absoluteLabel(operation.askedAt) },
  );
  if (operation.endedAt) {
    items.push({
      term: 'Ended',
      value: absoluteLabel(operation.endedAt),
      hint: `Took ${tookLabel(operation.askedAt, operation.endedAt)}`,
    });
  }
  if (policy) items.push({ term: 'Allowed by policy', value: policy });
  if (bypassed) items.push({ term: 'Approval', value: 'Skipped: break-glass was on' });
  items.push({
    term: 'Operation',
    value: (
      <Code>
        {operation.type} v{typeVersion}
      </Code>
    ),
  });
  return items;
}
