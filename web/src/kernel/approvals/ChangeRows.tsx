import { DescriptionList } from '../../ui/DescriptionList.tsx';
import { DataTable } from '../../ui/table/index.ts';
import type { HeldDisplayRow } from './api.ts';
import { changeColumns, namesTargets, targetText } from './columns.tsx';

/**
 * What an operation changes: a list of facts when its rows only name targets, a table when they change values. A plain
 * "Cluster" row is left out when the page names the cluster anyway; one with a current value says more, and stays.
 */
export function ChangeRows({
  display,
  clusterId,
  aligned,
}: Readonly<{
  display: readonly HeldDisplayRow[];
  clusterId?: string | null;
  /** The facts line up with the other lists of the page. */
  aligned?: boolean;
}>) {
  const rows = clusterId ? display.filter((row) => row.label !== 'Cluster' || row.from != null) : [...display];
  if (rows.length === 0) return null;
  if (namesTargets(rows)) {
    return (
      <DescriptionList items={rows.map((row) => ({ term: row.label, value: targetText(row) }))} aligned={aligned} />
    );
  }
  return (
    <DataTable
      variant="static"
      columnsMenu={false}
      label="Changes"
      columns={changeColumns()}
      data={rows}
      rowKey={(r) => r.label}
      height={{ maxRows: rows.length }}
      empty={null}
    />
  );
}
