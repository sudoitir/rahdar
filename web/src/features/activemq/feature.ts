import { CONTRACT, defineFeature } from '../../kernel/feature.ts';

/**
 * ActiveMQ Classic (ADR-0261): the backend's `activemq` system module. Classic's destinations, durable subscriptions,
 * messages, dead letters, transfers and topology are the shared screens, gated by the cluster's features, and its
 * connection is part of the shared add-a-cluster and connection settings forms, so it contributes no screen of its own.
 */
export const activemqFeature = defineFeature({
  contract: CONTRACT,
  id: 'activemq',
});
