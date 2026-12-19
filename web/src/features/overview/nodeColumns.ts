import { createElement } from 'react';
import { Text, VisuallyHidden } from '@mantine/core';

import { StatusBadge } from '../../ui/StatusBadge.tsx';
import { OverviewAnchor } from '../../ui/overview/OverviewLink.tsx';
import type { Column } from '../../ui/table/index.ts';
import type { OverviewNode } from './api.ts';

const NOT_REPORTED = 'Not reported';

const BADGE_TONE = { OK: 'neutral', UNKNOWN: 'neutral', WARN: 'warning', DANGER: 'danger' } as const;

const answeredWords = (node: OverviewNode) => (node.answered == null ? 'Unknown' : node.answered ? 'Yes' : 'No');

/**
 * The nodes of a cluster's overview. The name opens the node in Topology; the state is a word, coloured only when
 * something is wrong; a version the system does not report says so, with why on its title and to assistive technology.
 */
export function nodeColumns(clusterId: string): Column<OverviewNode>[] {
  return [
    {
      id: 'name',
      header: 'Name',
      accessor: (node) => node.name,
      cell: (node) =>
        createElement(OverviewAnchor, {
          link: { label: node.name, to: `/clusters/${clusterId}/topology`, search: { node: node.id } },
          children: node.name,
        }),
      kind: 'identifier',
      priority: 'essential',
    },
    {
      id: 'state',
      header: 'State',
      accessor: (node) => node.state,
      cell: (node) => createElement(StatusBadge, { tone: BADGE_TONE[node.tone] }, node.state),
      kind: 'status',
      priority: 'essential',
      badge: true,
    },
    { id: 'answered', header: 'Answered', accessor: answeredWords, kind: 'text', priority: 'high', max: 12 },
    { id: 'role', header: 'Role', accessor: (node) => node.role, kind: 'text', priority: 'high', max: 20 },
    {
      id: 'version',
      header: 'Version',
      accessor: (node) => node.version ?? NOT_REPORTED,
      cell: (node) =>
        node.version
          ? node.version
          : createElement(
              Text,
              { span: true, size: 'sm', c: 'dimmed', title: node.versionReason ?? undefined },
              NOT_REPORTED,
              node.versionReason ? createElement(VisuallyHidden, null, `. ${node.versionReason}`) : null,
            ),
      kind: 'text',
      priority: 'low',
      max: 20,
    },
  ];
}
