import { FEATURE } from '../../kernel/clusterFeatureIds.ts';

/** What a feature that writes changes, in words: Kafka Connect's actions change Connect, not the brokers. */
export function changesWords(featureId: string): string {
  if (featureId === FEATURE.kafkaConnectorsManage) return 'changes connectors on Kafka Connect';
  if (featureId === FEATURE.kafkaQuotasManage) return 'changes client quotas on the cluster';
  return 'changes the broker';
}
