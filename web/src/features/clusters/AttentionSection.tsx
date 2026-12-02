import { Link } from '@tanstack/react-router';
import { Text } from '@mantine/core';

import { Section } from '../../ui/Section.tsx';
import { StatusBadge } from '../../ui/StatusBadge.tsx';
import linkClasses from '../../ui/InlineLink.module.css';
import type { TopologyGraph } from './api.ts';
import { clusterTarget, toneBadge, toneWords } from './graphFacts.ts';
import classes from './AttentionSection.module.css';

/**
 * What needs attention, one row per finding: its subject, the words, and where to go. "Nothing needs attention" is
 * said only of a read that was whole; of a partial read the section says what could not be read instead, because
 * an empty list there is an absence, not a fact.
 */
export function AttentionSection({ graph, clusterId }: Readonly<{ graph: TopologyGraph; clusterId: string }>) {
  let body;
  if (graph.attention.length > 0) {
    body = (
      <ul className={classes.list}>
        {graph.attention.map((row) => {
          const target = row.path ? clusterTarget(clusterId, row.path) : null;
          return (
            <li key={row.id} className={classes.row}>
              <span className={classes.subject}>{row.subject}</span>
              {row.tone === 'ok' ? null : <StatusBadge tone={toneBadge(row.tone)}>{toneWords(row.tone)}</StatusBadge>}
              <span className={classes.words}>{row.words}</span>
              {target ? (
                <Link
                  to={target.to}
                  search={target.search}
                  className={linkClasses.link}
                  aria-label={`Open ${row.subject}`}
                >
                  Open
                </Link>
              ) : null}
            </li>
          );
        })}
      </ul>
    );
  } else if (graph.complete) {
    body = <Text size="sm">Nothing needs attention.</Text>;
  } else {
    body = (
      <Text size="sm">
        Nothing reported needs attention, but the read is incomplete:{' '}
        {graph.incompleteReason ?? 'part of the cluster could not be read'}
      </Text>
    );
  }
  return <Section title="Needs attention">{body}</Section>;
}
