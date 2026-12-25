import type { ReactNode } from 'react';
import { Text } from '@mantine/core';

import { ErrorState } from '../../ui/ErrorState.tsx';
import { LoadingState } from '../../ui/LoadingState.tsx';
import { SectionDescription } from '../../ui/Section.tsx';
import { useCluster, type ClusterDetail } from './api.ts';
import { ActiveMqConnectionForm } from './ActiveMqConnectionSettings.tsx';
import { DeclaredConnection } from './DeclaredConnection.tsx';
import { ConnectionWriteGate } from './ConnectionWriteGate.tsx';
import { ConnectionForm } from './ConnectionSettings.tsx';
import { KafkaConnectionForm } from './KafkaConnectionSettings.tsx';
import { storedKafka } from './kafkaConnection.ts';
import { RabbitMqConnectionForm } from './RabbitMqConnectionSettings.tsx';

/** A section's content once the cluster has loaded; until then a frame of its size, so nothing below moves. */
function SectionBody({
  cluster,
  blockSize,
  children,
}: Readonly<{
  cluster: ReturnType<typeof useCluster>;
  /** The height of the content that replaces the frame. */
  blockSize: string;
  children: (data: NonNullable<ReturnType<typeof useCluster>['data']>) => ReactNode;
}>) {
  if (cluster.data) return <>{children(cluster.data)}</>;
  if (cluster.isError) return <ErrorState error={cluster.error} onRetry={() => void cluster.refetch()} />;
  return <LoadingState label="Loading the cluster" blockSize={blockSize} />;
}

/** When a stored secret has to be entered again, for the systems that ask for it. */
function secretWords(system: string | undefined): string {
  if (system === 'rabbitmq') return ' A changed URL, endpoint or account needs its secret again.';
  if (system === 'activemq') return ' A changed address or user needs the password again.';
  return '';
}

/** The form of the cluster's own system. */
function ConnectionFields({
  data,
  connection,
}: Readonly<{ data: ClusterDetail; connection: NonNullable<ClusterDetail['connection']> }>) {
  if (connection.kafka) return <KafkaConnectionForm cluster={data} stored={storedKafka(connection.kafka)} />;
  return (
    <ConnectionWriteGate clusterId={data.id}>
      {connection.rabbitmq ? (
        <RabbitMqConnectionForm cluster={data} stored={connection.rabbitmq} />
      ) : connection.activemq ? (
        <ActiveMqConnectionForm cluster={data} stored={connection.activemq} />
      ) : (
        <ConnectionForm cluster={data} connection={connection} />
      )}
    </ConnectionWriteGate>
  );
}

/** Settings section: how Rahdar connects to this cluster, checked before it is saved. */
export function ConnectionSection({ clusterId }: Readonly<{ clusterId: string }>) {
  const cluster = useCluster(clusterId);
  return (
    <>
      <SectionDescription>
        {cluster.data?.connection?.declared
          ? "Declared in the server's clusters file. Change it there."
          : `Check a change first; nothing is saved until you save it.${secretWords(cluster.data?.system.id)}`}
      </SectionDescription>
      <SectionBody cluster={cluster} blockSize="24rem">
        {(data) => {
          if (!data.connection) {
            return <Text size="sm">You can see this cluster only through a team, so its connection is not shown.</Text>;
          }
          return data.connection.declared ? (
            <DeclaredConnection connection={data.connection} />
          ) : (
            <ConnectionFields data={data} connection={data.connection} />
          );
        }}
      </SectionBody>
    </>
  );
}
