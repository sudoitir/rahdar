/** What kind of log a subscription is read as. Kept apart from the page, so a row's menu can ask without loading it. */

/**
 * Whether this subscription is read as a partitioned log. The cluster's kind list is the authority
 * once it has loaded. Before that, a Kafka group on a topic is already known to be one, so the browse
 * controls are in the first paint instead of replacing the queue toolbar when the cluster arrives.
 */
export function isPartitionedLog(
  kind: string | undefined,
  kinds: readonly { id: string; partitioned?: boolean }[] | undefined,
): boolean {
  const listed = kind ? kinds?.find((item) => item.id === kind) : undefined;
  if (listed) return listed.partitioned === true;
  return kind === 'kafka.group-topic' || kind === 'rabbitmq.stream';
}

/** The kind a subscription is, from the cluster's kind list, when both are known. */
export function kindOfSubscription(
  kind: string | undefined,
  kinds:
    | readonly { id: string; resourceClass: string; verbs: string[]; label: { singular: string; plural: string } }[]
    | undefined,
) {
  return kind ? kinds?.find((item) => item.id === kind) : undefined;
}

/**
 * Whether the subscription's log is one stream rather than the partitions of a topic: a partitioned kind of the
 * subscription class that is not a consumer group's position on a topic. It has no partition to choose.
 */
function isSingleLog(kind: { id: string; resourceClass: string } | undefined, partitioned: boolean): boolean {
  return partitioned && kind?.resourceClass === 'SUBSCRIPTION' && kind.id !== 'kafka.group-topic';
}

/** What kind of log a subscription is read as, from its kind and the cluster's kind list. */
export function logShapeOf(
  kind: string,
  kinds: Parameters<typeof kindOfSubscription>[1],
): { partitioned: boolean; kindInfo: ReturnType<typeof kindOfSubscription>; singleLog: boolean } {
  const partitioned = isPartitionedLog(kind, kinds);
  const kindInfo = kindOfSubscription(kind, kinds);
  const singleLog = kindInfo ? isSingleLog(kindInfo, partitioned) : partitioned && kind !== 'kafka.group-topic';
  return { partitioned, kindInfo, singleLog };
}
