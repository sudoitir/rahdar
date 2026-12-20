import { useMemo, useRef } from 'react';
import { Button } from '@mantine/core';

import { DataTable } from '../../ui/table/index.ts';
import type { SearchRow, SearchSystem } from './api.ts';
import { searchColumns } from './columns.ts';
import { searchRowKey } from './useSqlStream.ts';
import { useSearchZone } from './scopeLabels.ts';
import classes from './ResultGrid.module.css';

/**
 * The messages of a search, in the console's data table: the same sizing and keyboard model as every other grid. The
 * order is frozen while rows stream: a tail's new rows are counted in an "N new" pill in the control row and merged when it
 * is pressed, so a row never moves under the pointer. Row click or Enter opens the inspector.
 */
export function ResultGrid({
  rows,
  systems,
  added,
  openKey,
  newCount,
  loading = false,
  freshKeys,
  empty,
  onOpen,
  onShowNew,
  onAtTopChange,
}: Readonly<{
  rows: SearchRow[];
  /** The systems of the clusters in the result, for the columns each system adds. */
  systems: ReadonlySet<SearchSystem>;
  /** Property names added as columns. */
  added?: readonly string[];
  /** The key of the row the inspector shows. */
  openKey?: string | null;
  /** Rows that arrived and wait to be merged. */
  newCount: number;
  loading?: boolean;
  freshKeys?: ReadonlySet<string>;
  /** Says why there are no rows and what to do next. */
  empty: React.ReactNode;
  onOpen: (row: SearchRow) => void;
  onShowNew: () => void;
  onAtTopChange?: (atTop: boolean) => void;
}>) {
  const [zone] = useSearchZone();
  const columns = useMemo(() => searchColumns({ zone, systems, added }), [zone, systems, added]);
  const frame = useRef<HTMLDivElement>(null);
  const showNew = () => {
    onShowNew();
    // The merged rows are at the top; the grid's scroller is the parent of the grid role.
    requestAnimationFrame(() => frame.current?.querySelector('[role="grid"]')?.parentElement?.scrollTo?.({ top: 0 }));
  };
  return (
    <div ref={frame} className={classes.frame}>
      <DataTable
        label="Messages found"
        storageKey="sql.search"
        height="fill"
        loading={loading}
        columns={columns}
        data={rows}
        rowKey={searchRowKey}
        onRowClick={onOpen}
        empty={empty}
        rowClassName={(r) => {
          const key = searchRowKey(r);
          if (key === openKey) return classes.open;
          return freshKeys?.has(key) ? classes.fresh : undefined;
        }}
        onAtTopChange={onAtTopChange}
        // The pill leads the grid's control row, beside Columns: it never covers a row or the header.
        toolbar={{
          start:
            newCount > 0 ? (
              <Button size="compact-xs" radius="xl" className={classes.pill} onClick={showNew}>
                {`${new Intl.NumberFormat('en-US').format(newCount)} new`}
              </Button>
            ) : null,
        }}
      />
    </div>
  );
}
