import { ActionIcon } from '@mantine/core';
import { IconPencil, IconTrash } from '@tabler/icons-react';

import { StatusBadge } from '../../ui/StatusBadge.tsx';
import type { Column } from '../../ui/table/index.ts';
import { commonName, validity, type CertificateView, type Validity } from './certificates.ts';
import classes from './Clusters.module.css';

const DAY = new Intl.DateTimeFormat('en-GB', { day: 'numeric', month: 'short', year: 'numeric', timeZone: 'UTC' });

const TONES: Record<Validity, 'neutral' | 'warning' | 'danger'> = {
  Valid: 'neutral',
  'Ends soon': 'warning',
  Expired: 'danger',
  Unknown: 'neutral',
};

function trusts(c: CertificateView): string {
  if (c.id === null || c.id === undefined) return 'Set on the server';
  return c.authorities.length === 0 ? 'What Java trusts' : c.authorities.map((a) => commonName(a.subject)).join(', ');
}

/** Its state with the day it ends, which is what a renewal is planned by. */
function stateLabel(c: CertificateView, now: number): string {
  const day = c.expiresAt ? DAY.format(new Date(c.expiresAt)) : '';
  switch (validity(c.expiresAt, now)) {
    case 'Valid':
      return `Valid until ${day}`;
    case 'Ends soon':
      return `Ends ${day}`;
    case 'Expired':
      return `Expired ${day}`;
    default:
      return 'Unknown';
  }
}

/** The certificates table: what each trusts and shows, until when, and which clusters use it. */
export function certificateColumns(
  now: number,
  onReplace: (c: CertificateView) => void,
  onDelete: (c: CertificateView) => void,
) {
  return [
    { id: 'name', header: 'Name', accessor: (c) => c.name, kind: 'identifier', priority: 'essential' },
    { id: 'trusts', header: 'Trusts', accessor: trusts, kind: 'identifier', priority: 'high' },
    {
      id: 'state',
      header: 'State',
      accessor: (c) => stateLabel(c, now),
      cell: (c) => {
        return <StatusBadge tone={TONES[validity(c.expiresAt, now)]}>{stateLabel(c, now)}</StatusBadge>;
      },
      kind: 'status',
      priority: 'essential',
    },
    {
      id: 'clusters',
      header: 'Used by',
      accessor: (c) => (c.clusters.length === 0 ? 'No cluster' : c.clusters.join(', ')),
      kind: 'text',
      priority: 'high',
    },
    {
      id: 'client',
      header: 'Client certificate',
      accessor: (c) => (c.client ? commonName(c.client.subject) : 'None'),
      kind: 'identifier',
      priority: 'low',
    },
    {
      id: 'actions',
      header: 'Actions',
      accessor: () => 'Edit Delete',
      cell: (c) =>
        c.id ? (
          <span className={classes.controls}>
            <ActionIcon variant="subtle" onClick={() => onReplace(c)} aria-label={`Replace ${c.name}`}>
              <IconPencil size="1rem" aria-hidden />
            </ActionIcon>
            <ActionIcon variant="subtle" onClick={() => onDelete(c)} aria-label={`Delete ${c.name}`}>
              <IconTrash size="1rem" aria-hidden />
            </ActionIcon>
          </span>
        ) : null,
      kind: 'status',
      priority: 'essential',
      min: 8,
    },
  ] satisfies Column<CertificateView>[];
}
