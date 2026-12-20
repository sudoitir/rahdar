import { Notice } from '../../ui/Notice.tsx';
import { KafkaAclNotice } from './KafkaAclNotice.tsx';
import { isLogDirRefusal, logDirMisses } from './partitionColumns.tsx';
import { isAuthorizationReason, unansweredOf, type PartitionPage, type PartitionRow } from './placement.ts';

/**
 * Why sizes and lag are missing, said once above a partition table: the log directories were refused or a broker did
 * not answer. Every partition is still listed. Nothing shows when every broker answered.
 */
export function LogDirNotice({
  clusterId,
  pages,
  rows,
}: Readonly<{ clusterId: string; pages: readonly PartitionPage[]; rows: readonly PartitionRow[] }>) {
  const reason = unansweredOf(pages) ?? logDirMisses(rows).join('; ');
  if (!reason) return null;
  if (isLogDirRefusal(reason) || isAuthorizationReason(reason)) {
    return (
      <KafkaAclNotice
        clusterId={clusterId}
        what="describe log directories, so replica sizes and lag are not shown"
        needs="Describe on the cluster resource"
      />
    );
  }
  return <Notice tone="warning" title={`Sizes and lag are not shown: ${reason}`} />;
}
