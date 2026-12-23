import { Code, Stack, Text } from '@mantine/core';
import { Link } from '@tanstack/react-router';

import { DescriptionList, type DescriptionItem } from '../../ui/DescriptionList.tsx';
import { EmptyState } from '../../ui/EmptyState.tsx';
import linkClasses from '../../ui/InlineLink.module.css';
import { Notice } from '../../ui/Notice.tsx';
import { Section } from '../../ui/Section.tsx';
import { DataTable } from '../../ui/table/index.ts';
import type { ConnectionCheck } from './api.ts';
import { CAUSE_WORDS, CHECK_ENDPOINT_COLUMNS, CHECK_NODE_COLUMNS } from './checkColumns.tsx';
import {
  failedServices,
  GATE_PREFIX,
  isService,
  SERVICE_CAPABILITIES,
  systemWords,
  twoServing,
  unreachedNodes,
  untestedNodes,
} from './connectionCheck.ts';

function quorumWords(check: ConnectionCheck): string {
  const { quorum } = check;
  if (!quorum) return 'Not read';
  if (quorum.available) return `${quorum.voters ?? 'Unknown'} voters, leader is broker ${quorum.leader ?? 'unknown'}`;
  return `Unavailable: ${quorum.reason ?? 'the cluster does not expose it'}`;
}

/** What the check says about the cluster as a whole, for the facts it has. */
function facts(check: ConnectionCheck): DescriptionItem[] {
  const kafka = check.system === 'kafka';
  const items: DescriptionItem[] = [
    {
      term: 'Version',
      value: check.version
        ? `${systemWords(check.system)} ${check.version.text}`
        : `Not read: ${check.failure ? 'the check failed, see the cause above' : 'no node answered'}`,
      hint: check.version && !check.version.exact ? 'A lower bound: the cluster reports no exact version.' : undefined,
    },
  ];
  if (check.version?.mode || kafka) items.push({ term: 'Mode', value: check.version?.mode ?? 'Not reported' });
  const named = check.system === 'rabbitmq' ? 'Cluster name' : 'Cluster id';
  if (check.clusterId || kafka) items.push({ term: named, value: check.clusterId ?? 'Not reported' });
  if (check.quorum || kafka) items.push({ term: 'Controller quorum', value: quorumWords(check) });
  return items;
}

/** What the check warns of before the facts: the failure, a cluster already registered, and nodes or endpoints not reached. */
function CheckNotices({ check, selfId }: Readonly<{ check: ConnectionCheck; selfId?: string }>) {
  const unreached = unreachedNodes(check);
  const services = failedServices(check);
  const endpoints = (check.endpoints ?? []).filter((e) => !isService(e));
  const downEndpoints = endpoints.filter((e) => e.outcome !== 'OK');
  const rabbit = check.system === 'rabbitmq';
  const other = check.alreadyRegistered && check.alreadyRegistered.id !== selfId ? check.alreadyRegistered : null;
  const untested = untestedNodes(check);
  const newerThanTested = untested
    .map((node) => `${node.id} runs ${systemWords(check.system)} ${node.version}`)
    .join('; ');
  return (
    <>
      {check.failure ? (
        <Notice title={CAUSE_WORDS[check.failure.cause] ?? check.failure.cause} tone="danger">
          <Stack gap="xs">
            <Text size="sm">{check.failure.message}</Text>
            <Text size="sm">{`Next: ${check.failure.next}`}</Text>
          </Stack>
        </Notice>
      ) : null}
      {!check.failure && twoServing(check) ? (
        <Notice title="Two nodes both serve this store" tone="danger">
          {`${check.nodes
            .filter((n) => n.serving === 'ACTIVE')
            .map((n) => n.id)
            .join(
              ' and ',
            )} both answer as the live broker. Two live brokers on one store corrupt it, so Rahdar will not register them. Stop one, then check again.`}
        </Notice>
      ) : null}
      {other ? (
        <Notice
          title="This cluster is already registered"
          tone="danger"
          action={
            <Link to={`/clusters/${other.id}`} className={linkClasses.link}>
              {`Open ${other.name}`}
            </Link>
          }
        >
          {`It is the same cluster as ${other.name}, so registering it again would show the same brokers twice.`}
        </Notice>
      ) : null}
      {!check.failure && unreached.length > 0 && unreached.length < check.nodes.length ? (
        <Notice title="Some nodes were not reached" tone="warning">
          {`${unreached.join(', ')} did not answer at the address Rahdar was given for it. ${rabbit ? '' : 'If it is a Kafka broker, its advertised listeners must be reachable from Rahdar. '}You can still register the cluster; it will be shown degraded.`}
        </Notice>
      ) : null}
      {!check.failure && unreached.length > 0 && unreached.length === check.nodes.length ? (
        <Notice title="No node was reached" tone="danger">
          {rabbit
            ? 'Fix the management URLs or the network, then check again.'
            : 'Fix the addresses, the advertised listeners or the network, then check again.'}
        </Notice>
      ) : null}
      {!check.failure && downEndpoints.length > 0 && downEndpoints.length < endpoints.length ? (
        <Notice title="Some endpoints were not reached" tone="warning">
          {`${downEndpoints.map((e) => e.address).join(', ')} did not answer. The endpoints that did are enough to register the cluster; fix the others or remove them from the connection.`}
        </Notice>
      ) : null}
      {services ? (
        <Notice title={services.title} tone="warning">
          {services.words}
        </Notice>
      ) : null}
      {untested.length > 0 ? (
        <Notice title={`Newer ${systemWords(check.system)} than Rahdar has tested`} tone="warning">
          {`${newerThanTested}. Registration will go ahead, but this release is outside the range Rahdar's tests cover, so a management call may behave differently. The supported versions page lists the tested range.`}
        </Notice>
      ) : null}
    </>
  );
}

/**
 * What a connection check found, for any system, in registering and in editing: why it failed and what to
 * do, the version with its bound and mode, every node with where Rahdar reached it and how, the quorum, what
 * the account may do, and the capabilities the cluster lacks, each with its reason. `selfId` is the cluster
 * being edited, which is not "another cluster" to itself.
 */
export function ConnectionCheckPanel({ check, selfId }: Readonly<{ check: ConnectionCheck; selfId?: string }>) {
  const endpoints = check.endpoints ?? [];
  // A feature the system cannot have is a fact about it, not something this account lacks.
  const lacking = check.access.filter(
    (a) => a.status !== 'AVAILABLE' && a.applicable !== false && !SERVICE_CAPABILITIES.has(a.capability),
  );
  const passiveBackup = check.nodes.some((n) => n.artemis?.core === 'NOT_TRIED' && n.artemis.haRole === 'BACKUP');
  return (
    <Stack gap="sm" aria-live="polite">
      <CheckNotices check={check} selfId={selfId} />
      <DescriptionList label="What the check found" columns={2} items={facts(check)} />

      <DataTable
        variant="static"
        label="Nodes found by the check"
        storageKey="clusters.check"
        columns={CHECK_NODE_COLUMNS}
        data={check.nodes}
        rowKey={(n) => n.id}
        height={{ maxRows: Math.max(check.nodes.length, 1) }}
        empty={
          check.failure ? (
            <EmptyState kind="empty" title="No node was listed" description="The check stopped at the cause above." />
          ) : (
            <EmptyState kind="empty" title="No node was found" description="The check reached no node." />
          )
        }
      />
      {endpoints.length > 0 ? (
        <DataTable
          variant="static"
          label="Endpoints tried by the check"
          storageKey="clusters.check.endpoints"
          columns={CHECK_ENDPOINT_COLUMNS}
          data={endpoints}
          rowKey={(e) => `${e.plane}:${e.address}`}
          height={{ maxRows: endpoints.length }}
          empty={<EmptyState kind="empty" title="No endpoint was tried" description="The check tried none." />}
        />
      ) : null}
      {passiveBackup ? (
        <Text size="xs" c="dimmed">
          A passive backup opens no Core acceptor, so its Core account is not asked. It is tried once the backup takes
          over.
        </Text>
      ) : null}

      {lacking.length > 0 ? (
        <Section title="What this account cannot do" headingLevel={3}>
          <Stack gap="xs" component="ul" m={0} pl="md">
            {lacking.map((a) => (
              <li key={a.capability}>
                <Text size="sm">
                  <strong>
                    {a.capability.startsWith(GATE_PREFIX) ? a.capability.slice(GATE_PREFIX.length) : a.capability}
                  </strong>
                  {a.status === 'UNKNOWN' ? ' (not established)' : ' (unavailable)'}
                  {a.reason ? `: ${a.reason}` : ''}
                </Text>
                {(a.remedy ?? a.snippet) ? (
                  <Stack gap="xs" mt="xs">
                    {a.remedy ? (
                      <Text size="xs" c="dimmed">
                        {a.remedy.text}
                      </Text>
                    ) : null}
                    <Code block fz="xs" style={{ whiteSpace: 'pre-wrap' }}>
                      {(a.remedy?.snippet ?? a.snippet ?? '').trimEnd()}
                    </Code>
                  </Stack>
                ) : null}
              </li>
            ))}
          </Stack>
        </Section>
      ) : null}
    </Stack>
  );
}
