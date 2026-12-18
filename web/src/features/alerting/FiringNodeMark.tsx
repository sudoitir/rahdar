import { VisuallyHidden } from '@mantine/core';
import { IconBellRinging } from '@tabler/icons-react';

import { useFiringAlerts } from './api.ts';
import styles from './FiringNodeMark.module.css';

const NODE_SUBJECT_PREFIX = 'node:';

/**
 * A mark on a topology tile and in its panel while an alert on one of its nodes is firing (`topology.node.marks`): a bell
 * and the word "Alert", so it is read without colour and without the legend.
 */
export function FiringNodeMark({ clusterId, nodeIds }: { clusterId: string; nodeIds: string[] }) {
  const firing = useFiringAlerts(clusterId);
  const count = (firing.data ?? []).filter(
    (f) =>
      f.subjectKey.startsWith(NODE_SUBJECT_PREFIX) && nodeIds.includes(f.subjectKey.slice(NODE_SUBJECT_PREFIX.length)),
  ).length;
  if (count === 0) return null;
  const words = count === 1 ? 'An alert is firing on this node' : count + ' alerts are firing on this node';
  return (
    <span className={styles.mark} title={words}>
      <IconBellRinging className={styles.icon} aria-hidden="true" />
      <span aria-hidden="true">Alert</span>
      <VisuallyHidden>{words}</VisuallyHidden>
    </span>
  );
}
