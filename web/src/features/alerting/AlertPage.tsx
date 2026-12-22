import type { ReactNode } from 'react';
import { Button } from '@mantine/core';
import { Link, useParams } from '@tanstack/react-router';

import { refOf, subscriptionId, subscriptionRef } from '../../kernel/api/resourceId.ts';
import { useCan } from '../../kernel/auth/useCan.ts';
import { useClusterKinds } from '../../kernel/shell/useClusterSystem.ts';
import { useSlot } from '../../kernel/slots.ts';
import { absoluteLabel, elapsedLabel, useServerNow } from '../../kernel/time/time.ts';
import { useDisplayZone } from '../../kernel/time/timezone.ts';
import { DescriptionList, type DescriptionItem } from '../../ui/DescriptionList.tsx';
import { EmptyState } from '../../ui/EmptyState.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import link from '../../ui/InlineLink.module.css';
import { LoadingState } from '../../ui/LoadingState.tsx';
import { Notice } from '../../ui/Notice.tsx';
import { notify, type ActionVerb } from '../../ui/notify.ts';
import { Page } from '../../ui/Page.tsx';
import { PageHeader } from '../../ui/PageHeader.tsx';
import { PermissionGate } from '../../ui/PermissionGate.tsx';
import { permissionGate } from '../../ui/permissionGate.ts';
import { safeHref } from '../../ui/safeHref.ts';
import { useCluster } from '../clusters/index.ts';
import classes from './AlertPage.module.css';
import { AlertTimeline } from './AlertTimeline.tsx';
import { useAlert, useAnswerAlert, type AlertAnswer, type AlertDetailView } from './api.ts';
import { SeverityBadge } from './cells.tsx';
import { endedWords } from './timeline.ts';
import { conditionWords } from './words.ts';
import { formatNumber } from '../../ui/number.ts';

const VERBS: Readonly<Record<AlertAnswer['kind'], ActionVerb>> = {
  acknowledge: { verb: 'Acknowledge', past: 'Acknowledged', progressive: 'Acknowledging' },
  release: { verb: 'Release', past: 'Released', progressive: 'Releasing' },
  note: { verb: 'Add note', past: 'Added a note', progressive: 'Adding a note' },
};

const NOOP = () => {};

/** How the subscription the alert is about does now, from the features that know. */
function SubjectNow({ clusterId, name, part }: Readonly<{ clusterId: string; name: string; part: 'first' | 'rest' }>) {
  // The first says how it does now, above what happened; the others, such as its charts, are for after that.
  const all = useSlot('alert.subject.panels');
  const panels = part === 'first' ? all.slice(0, 1) : all.slice(1);
  const kinds = useClusterKinds(clusterId)?.kinds;
  if (panels.length === 0 || !kinds?.some((k) => k.resourceClass === 'SUBSCRIPTION')) return null;
  const subscription = refOf(subscriptionId(kinds, name));
  return (
    <div className={classes.now}>
      {panels.map(({ id, Component }) => (
        <Component key={id} clusterId={clusterId} subscription={subscription} onClose={NOOP} />
      ))}
    </div>
  );
}

function Subject({ clusterId, name }: Readonly<{ clusterId: string; name: string }>) {
  const kinds = useClusterKinds(clusterId)?.kinds;
  // The link needs the cluster's kinds; until they are here, and when the cluster cannot be read, the name stands alone.
  if (!kinds?.some((k) => k.resourceClass === 'SUBSCRIPTION')) return name;
  const id = subscriptionId(kinds, name);
  return (
    <Link
      to={`/clusters/${clusterId}/subscriptions/${encodeURIComponent(subscriptionRef({ id, name }))}/messages`}
      className={link.link}
    >
      {name}
    </Link>
  );
}

function facts(detail: AlertDetailView, clusterName: string | undefined): DescriptionItem[] {
  const { alert, rule, subject, owner, earlier } = detail;
  const items: DescriptionItem[] = [];
  if (alert.clusterId) {
    items.push({
      term: 'Cluster',
      value: (
        <Link to={`/clusters/${alert.clusterId}`} className={link.link}>
          {clusterName ?? alert.clusterId}
        </Link>
      ),
    });
    if (subject.subscription) {
      items.push({
        term: 'Subscription',
        value: <Subject clusterId={alert.clusterId} name={subject.subscription} />,
      });
    }
  }
  if (owner) items.push({ term: 'Owner', value: owner });
  if (!alert.resolvedAt && !alert.acknowledgedBy) items.push({ term: 'Acknowledged by', value: 'Nobody yet' });
  const runbook = safeHref(rule?.runbookUrl);
  if (runbook) {
    items.push({
      term: 'Runbook',
      value: (
        <a href={runbook} target="_blank" rel="noreferrer" className={link.link}>
          {runbook}
        </a>
      ),
    });
  }
  items.push({ term: 'Started', value: absoluteLabel(alert.startedAt) });
  if (alert.resolvedAt) items.push({ term: endedWords(alert.closedBecause), value: absoluteLabel(alert.resolvedAt) });
  if (earlier.length > 0) {
    items.push({
      term: 'Before',
      value: (
        <ul className={classes.earlier}>
          {earlier.map((f) => (
            <li key={f.seq}>
              <Link to={`/alerts/${f.seq}`} className={link.link}>
                {absoluteLabel(f.startedAt)}
              </Link>
              {f.resolvedAt ? ` for ${elapsedLabel(Date.parse(f.resolvedAt) - Date.parse(f.startedAt))}` : ''}
            </li>
          ))}
        </ul>
      ),
    });
  }
  return items;
}

/**
 * One alert, for the person it woke: what is wrong and since when, who has it, how it does now and what happened around
 * it. A notification links here.
 */
export function AlertPage() {
  const { seq } = useParams({ strict: false }) as { seq: string };
  const query = useAlert(Number(seq));
  const parent = (
    <Link to="/alerts" className={classes.parent}>
      Alerts
    </Link>
  );
  if (query.data) {
    // Keyed: a note half written for one alert must not follow the reader to another.
    return (
      <Alert
        key={query.data.alert.seq}
        detail={query.data}
        parent={parent}
        behind={query.isError ? <NotRefreshed onRetry={() => void query.refetch()} /> : null}
      />
    );
  }
  return (
    <Page>
      <PageHeader title={`Alert ${seq}`} parent={parent} />
      {query.isPending ? <LoadingState label="Loading the alert" blockSize="12rem" /> : null}
      {query.isError && query.error.status === 404 ? (
        <EmptyState
          kind="empty"
          title="There is no such alert"
          description="It was removed with old history, or you may not read it."
        />
      ) : null}
      {query.isError && query.error.status !== 404 ? (
        <ErrorState error={query.error} onRetry={() => void query.refetch()} />
      ) : null}
    </Page>
  );
}

/** The alert could be read before and not now, so what stands below may have changed. */
function NotRefreshed({ onRetry }: Readonly<{ onRetry: () => void }>) {
  return (
    <Notice tone="warning" title="This alert could not be refreshed">
      It may have changed since.{' '}
      <Button size="compact-xs" variant="default" onClick={onRetry}>
        Retry
      </Button>
    </Notice>
  );
}

function Alert({
  detail,
  parent,
  behind,
}: Readonly<{ detail: AlertDetailView; parent: ReactNode; behind: ReactNode }>) {
  useDisplayZone();
  const { alert, rule, subject } = detail;
  const now = useServerNow(1_000);
  const cluster = useCluster(alert.clusterId ?? '');
  const answer = useAnswerAlert(alert.seq);
  const { can, loading } = useCan();
  // While grants load, offer the controls; the server is the enforcement point.
  const canWrite = loading || can('alert:write', alert.clusterId ?? undefined);

  const gate = permissionGate(canWrite, 'alert:write', {
    loading,
    scope: alert.clusterId ? 'cluster' : 'installation',
  });

  const send = (body: AlertAnswer) =>
    answer.mutateAsync(body).then(
      () => {
        notify.succeeded({ action: VERBS[body.kind], subject: `alert on ${subject.label}` });
        return true;
      },
      (error) => {
        notify.settle(error, {
          action: VERBS[body.kind],
          subject: `alert on ${subject.label}`,
          cause: error.message,
          next: error.type.endsWith('alert-ended')
            ? 'You can still write a note on it.'
            : 'The page shows the alert as it is now. Try again if your answer is missing.',
        });
        return false;
      },
    );

  const ended = alert.resolvedAt ? Date.parse(alert.resolvedAt) : undefined;
  const lasted = elapsedLabel((ended ?? now) - Date.parse(alert.startedAt));
  const holder = alert.acknowledgedBy;
  return (
    <Page>
      <PageHeader
        title={subject.subscription ?? subject.label}
        parent={parent}
        meta={
          <>
            <SeverityBadge severity={alert.severity} />
            <span className={classes.state}>{ended ? `Ended after ${lasted}` : `Firing for ${lasted}`}</span>
            {holder ? <span>Acknowledged by {holder}</span> : null}
            {alert.heldSince ? <span>Not sent, because of maintenance</span> : null}
          </>
        }
        actions={
          ended ? null : (
            <PermissionGate verdict={gate} what="answering the alert">
              <Button
                variant={holder ? 'default' : 'filled'}
                disabled={!canWrite}
                loading={answer.isPending && answer.variables.kind !== 'note'}
                onClick={() => void send({ kind: holder ? 'release' : 'acknowledge' })}
              >
                {holder ? 'Release' : 'Acknowledge'}
              </Button>
            </PermissionGate>
          )
        }
      />
      {behind}
      <p className={classes.lead}>
        {alert.ruleName}
        <span className={classes.condition}>
          {rule ? `: ${conditionWords(rule)}` : ''}
          {alert.value === null || alert.value === undefined ? '' : `, ${formatNumber(alert.value)} when it started`}
        </span>
      </p>
      <div className={classes.body}>
        <div className={classes.main}>
          {alert.clusterId && subject.subscription && !ended ? (
            <SubjectNow clusterId={alert.clusterId} name={subject.subscription} part="first" />
          ) : null}
          <AlertTimeline
            detail={detail}
            gate={gate}
            saving={answer.isPending && answer.variables.kind === 'note'}
            onNote={(text) => send({ kind: 'note', text })}
          />
          {alert.clusterId && subject.subscription && !ended ? (
            <SubjectNow clusterId={alert.clusterId} name={subject.subscription} part="rest" />
          ) : null}
        </div>
        <aside className={classes.side} aria-label="About this alert">
          <DescriptionList items={facts(detail, cluster.data?.name)} stacked />
        </aside>
      </div>
    </Page>
  );
}
