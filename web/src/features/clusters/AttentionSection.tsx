import { Link } from '@tanstack/react-router';
import { Text } from '@mantine/core';

import { Section } from '../../ui/Section.tsx';
import { StatusBadge } from '../../ui/StatusBadge.tsx';
import linkClasses from '../../ui/InlineLink.module.css';
import type { TopologyGraph } from './api.ts';
import { clusterTarget, toneBadge, toneWords } from './graphFacts.ts';
import { partialRead, unreadRows } from './topologyView.ts';
import classes from './AttentionSection.module.css';

/**
 * What needs attention, one row per finding: its subject, the words, and where to go. "Nothing needs attention" is
 * said only of a read that was whole; of a partial read the section says what could not be read instead, because
 * an empty list there is an absence, not a fact.
 */
export function AttentionSection({ graph, clusterId }: Readonly<{ graph: TopologyGraph; clusterId: string }>) {
  const rows = [...graph.attention, ...unreadRows(graph)];
  const partial = partialRead(graph);
  let body;
  if (rows.length > 0) {
    body = (
      <ul className={classes.list}>
        {rows.map((row) => {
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
  } else if (!partial) {
    body = <Text size="sm">Nothing needs attention.</Text>;
  } else {
    body = (
      <Text size="sm">
        Nothing reported needs attention, but the read is incomplete, so this list may be missing what the unread part
        would show.
      </Text>
    );
  }
  return (
    <Section title="Needs attention">
      {body}
      {rows.length > 0 && partial ? (
        <Text size="sm" c="dimmed" mt="xs">
          The read is incomplete, so this list may be missing what the unread part would show.
        </Text>
      ) : null}
    </Section>
  );
}
