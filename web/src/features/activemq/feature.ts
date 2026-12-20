import { CONTRACT, defineFeature } from '../../kernel/feature.ts';
import { FEATURE } from '../../kernel/clusterFeatureIds.ts';
import { SendToDestination } from './SendToDestination.tsx';

/**
 * ActiveMQ Classic (ADR-0261): the backend's `activemq` system module. Classic's destinations, durable subscriptions,
 * messages, dead letters, transfers and topology are the shared screens, gated by the cluster's features, and its
 * connection is part of the shared add-a-cluster and connection settings forms. It contributes no screen of its own, only
 * what a Classic destination has that no other system's does: a message sent to a topic itself.
 */
export const activemqFeature = defineFeature({
  contract: CONTRACT,
  id: 'activemq',
  slots: {
    'destination.actions': [
      {
        id: 'activemq.send',
        order: 30,
        section: 'operate',
        feature: FEATURE.systemActivemq,
        Component: SendToDestination,
      },
    ],
  },
});
