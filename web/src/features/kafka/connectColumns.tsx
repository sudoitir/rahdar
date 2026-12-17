import { Link } from '@tanstack/react-router';

import linkClasses from '../../ui/InlineLink.module.css';
import { StatusBadge } from '../../ui/StatusBadge.tsx';
import type { Column } from '../../ui/table/index.ts';
import type { ConnectorRow, ConnectorTask } from './connectApi.ts';
import { errorWords, shownState, simpleClassName, stateWord, tasksWords } from './connectWords.ts';

export const StateBadge = ({ state, tasksFailed = 0 }: Readonly<{ state: string; tasksFailed?: number }>) => {
  const { word, tone } = shownState({ state, tasksFailed });
  return <StatusBadge tone={tone}>{word}</StatusBadge>;
};

/** The connector list's columns: failed ones first as the server orders them, each with its state and error in words. */
export function connectorColumns(clusterId: string): Column<ConnectorRow>[] {
  return [
    {
      id: 'name',
      header: 'Connector',
      accessor: (c) => c.name,
      cell: (c) => (
        <Link to={`/clusters/${clusterId}/kafka/connect/${encodeURIComponent(c.name)}`} className={linkClasses.link}>
          {c.name}
        </Link>
      ),
      kind: 'identifier',
      priority: 'essential',
      min: 30,
    },
    {
      id: 'state',
      header: 'State',
      accessor: (c) => shownState(c).word,
      cell: (c) => <StateBadge state={c.state} tasksFailed={c.tasksFailed} />,
      kind: 'status',
      badge: true,
      priority: 'essential',
      // A fixed width: a "Task failed" badge is wider than the header, and a column re-solved when rows arrive shifts the grid.
      min: 14,
      max: 14,
    },
    { id: 'tasks', header: 'Tasks', accessor: tasksWords, kind: 'status', priority: 'essential', min: 26, max: 26 },
    {
      id: 'error',
      header: 'Error',
      accessor: (c) => errorWords(c.error),
      kind: 'text',
      priority: 'high',
      description: 'What the worker reported, without the exception class. Open the connector for the trace.',
    },
    { id: 'type', header: 'Type', accessor: (c) => c.type.toLowerCase(), kind: 'status', priority: 'high' },
    {
      id: 'plugin',
      header: 'Class',
      accessor: (c) => simpleClassName(c.plugin),
      cell: (c) => <span title={c.plugin}>{simpleClassName(c.plugin)}</span>,
      kind: 'code',
      priority: 'low',
    },
    { id: 'worker', header: 'Worker', accessor: (c) => c.worker ?? '', kind: 'code', priority: 'low' },
  ];
}

/** The task table of one connector. */
export const TASK_COLUMNS: Column<ConnectorTask>[] = [
  { id: 'id', header: 'Task', accessor: (t) => t.id, kind: 'number', priority: 'essential' },
  {
    id: 'state',
    header: 'State',
    accessor: (t) => stateWord(t.state),
    cell: (t) => <StateBadge state={t.state} />,
    kind: 'status',
    badge: true,
    priority: 'essential',
  },
  { id: 'worker', header: 'Worker', accessor: (t) => t.worker ?? '', kind: 'code', priority: 'high' },
  { id: 'error', header: 'Error', accessor: (t) => errorWords(t.trace), kind: 'text', priority: 'essential' },
];
