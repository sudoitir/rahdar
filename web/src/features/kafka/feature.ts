import {
  IconGauge,
  IconPlugConnected,
  IconLock,
  IconSchema,
  IconStack2,
  IconUsersGroup,
  IconArrowsTransferUp,
} from '@tabler/icons-react';
import { FEATURE } from '../../kernel/clusterFeatureIds.ts';
import { createRoute } from '@tanstack/react-router';

import { CONTRACT, defineFeature } from '../../kernel/feature.ts';
import { lazyFeatureView } from '../../kernel/routing/lazy.tsx';
import { clusterRoute } from '../../kernel/routing/roots.ts';
import { CreateTopicForm } from './CreateTopicForm.tsx';
import { TopicConfiguration, TopicPartitions } from './rowActions.tsx';
import { DeleteTopic, IncreasePartitions } from './TopicLifecycleActions.tsx';
import {
  validateAclSearch,
  validateConnectSearch,
  validateGroupsSearch,
  validateQuotasSearch,
  validateReplicationSearch,
  validateResetSearch,
  validateSchemasSearch,
} from './search.ts';

const view = <K extends string>(feature: string, load: () => Promise<Record<K, () => React.ReactNode>>, name: K) =>
  lazyFeatureView('kafka', load, name, feature);

const groupsRoute = createRoute({
  getParentRoute: () => clusterRoute,
  path: 'kafka/groups',
  component: view(FEATURE.kafkaGroups, () => import('./GroupsView.tsx'), 'GroupsView'),
  validateSearch: validateGroupsSearch,
});

const groupRoute = createRoute({
  getParentRoute: () => clusterRoute,
  path: 'kafka/groups/$group',
  component: view(FEATURE.kafkaGroups, () => import('./GroupView.tsx'), 'GroupView'),
});

const groupResetRoute = createRoute({
  getParentRoute: () => clusterRoute,
  path: 'kafka/groups/$group/reset',
  component: view(FEATURE.kafkaGroups, () => import('./OffsetResetView.tsx'), 'OffsetResetView'),
  validateSearch: validateResetSearch,
});

const topicConfigRoute = createRoute({
  getParentRoute: () => clusterRoute,
  path: 'kafka/topics/$topic/config',
  component: view(FEATURE.systemKafka, () => import('./TopicConfigView.tsx'), 'TopicConfigView'),
});

const partitionsRoute = createRoute({
  getParentRoute: () => clusterRoute,
  path: 'kafka/topics/$topic',
  component: view(FEATURE.systemKafka, () => import('./PartitionsView.tsx'), 'PartitionsView'),
});

const replicationRoute = createRoute({
  getParentRoute: () => clusterRoute,
  path: 'kafka/replication',
  component: view(FEATURE.kafkaReplication, () => import('./ReplicationView.tsx'), 'ReplicationView'),
  validateSearch: validateReplicationSearch,
});

const brokerConfigRoute = createRoute({
  getParentRoute: () => clusterRoute,
  path: 'kafka/brokers/$broker/config',
  component: view(FEATURE.kafkaReplication, () => import('./BrokerConfigView.tsx'), 'BrokerConfigView'),
});

const aclsRoute = createRoute({
  getParentRoute: () => clusterRoute,
  path: 'kafka/acls',
  component: view(FEATURE.kafkaAcls, () => import('./AclsView.tsx'), 'AclsView'),
  validateSearch: validateAclSearch,
});

const quotasRoute = createRoute({
  getParentRoute: () => clusterRoute,
  path: 'kafka/quotas',
  component: view(FEATURE.kafkaQuotas, () => import('./QuotasView.tsx'), 'QuotasView'),
  validateSearch: validateQuotasSearch,
});

const connectRoute = createRoute({
  getParentRoute: () => clusterRoute,
  path: 'kafka/connect',
  component: view(FEATURE.kafkaConnectors, () => import('./ConnectView.tsx'), 'ConnectView'),
  validateSearch: validateConnectSearch,
});

const connectorRoute = createRoute({
  getParentRoute: () => clusterRoute,
  path: 'kafka/connect/$connector',
  component: view(FEATURE.kafkaConnectors, () => import('./ConnectorView.tsx'), 'ConnectorView'),
});

const transactionsRoute = createRoute({
  getParentRoute: () => clusterRoute,
  path: 'kafka/transactions',
  component: view(FEATURE.kafkaTransactions, () => import('./TransactionsView.tsx'), 'TransactionsView'),
});

const schemasRoute = createRoute({
  getParentRoute: () => clusterRoute,
  path: 'kafka/schemas',
  component: view(FEATURE.kafkaSchemas, () => import('./SchemasView.tsx'), 'SchemasView'),
  validateSearch: validateSchemasSearch,
});

const schemaSubjectRoute = createRoute({
  getParentRoute: () => clusterRoute,
  path: 'kafka/schemas/$subject',
  component: view(FEATURE.kafkaSchemas, () => import('./SubjectView.tsx'), 'SubjectView'),
});

/**
 * Apache Kafka (ADR-0216): consumer groups with their offsets and the reset of them, topic and broker configuration,
 * ACLs, transactions, partition placement and replication. Every view is for a Kafka cluster;
 * another system's cluster answers its addresses with the not-found page.
 */
export const kafkaFeature = defineFeature({
  contract: CONTRACT,
  id: 'kafka',
  routes: {
    cluster: [
      groupsRoute,
      groupRoute,
      groupResetRoute,
      topicConfigRoute,
      partitionsRoute,
      aclsRoute,
      quotasRoute,
      connectRoute,
      connectorRoute,
      transactionsRoute,
      brokerConfigRoute,
      replicationRoute,
      schemasRoute,
      schemaSubjectRoute,
    ],
  },
  nav: [
    {
      group: 'messaging',
      order: 30,
      label: 'Consumer groups',
      icon: IconUsersGroup,
      path: 'kafka/groups',
      keeps: ['q', 'type', 'state'],
      feature: FEATURE.kafkaGroups,
      permission: 'subscription:read',
    },
    {
      group: 'messaging',
      order: 35,
      label: 'Kafka Connect',
      icon: IconPlugConnected,
      path: 'kafka/connect',
      keeps: ['q', 'state'],
      feature: FEATURE.kafkaConnectors,
      permission: 'connector:read',
    },
    {
      group: 'activity',
      order: 30,
      label: 'Transactions',
      icon: IconArrowsTransferUp,
      path: 'kafka/transactions',
      feature: FEATURE.kafkaTransactions,
      permission: 'transaction:read',
    },
    {
      group: 'observe',
      order: 12,
      label: 'Replication',
      icon: IconStack2,
      path: 'kafka/replication',
      feature: FEATURE.kafkaReplication,
      permission: 'destination:read',
    },
    {
      group: 'configuration',
      order: 40,
      label: 'ACLs',
      icon: IconLock,
      path: 'kafka/acls',
      keeps: ['principal', 'resource'],
      feature: FEATURE.kafkaAcls,
      permission: 'access-rule:read',
    },
    {
      group: 'configuration',
      order: 45,
      label: 'Client quotas',
      icon: IconGauge,
      path: 'kafka/quotas',
      keeps: ['type', 'name'],
      feature: FEATURE.kafkaQuotas,
      permission: 'quota:read',
    },
    {
      group: 'configuration',
      order: 50,
      label: 'Schemas',
      icon: IconSchema,
      path: 'kafka/schemas',
      keeps: ['tab', 'q'],
      feature: FEATURE.kafkaSchemas,
      permission: 'schema:read',
    },
  ],
  slots: {
    'destination.actions': [
      { id: 'kafka.topic.placement', order: 14, section: 'open', Component: TopicPartitions },
      { id: 'kafka.topic.configuration', order: 15, section: 'open', Component: TopicConfiguration },
      { id: 'kafka.topic.partitions', order: 16, section: 'operate', Component: IncreasePartitions },
      { id: 'kafka.topic.delete', order: 20, section: 'destroy', Component: DeleteTopic },
    ],
    'destinations.create': [
      { id: 'kafka.topic.create', order: 10, feature: FEATURE.systemKafka, Component: CreateTopicForm },
    ],
  },
});
