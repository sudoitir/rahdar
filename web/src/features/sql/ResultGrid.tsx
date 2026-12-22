import { useMemo, useRef, useState } from 'react';
import { Button } from '@mantine/core';

import { DataTable } from '../../ui/table/index.ts';
import type { SearchRow, SearchSystem } from './api.ts';
import { searchColumns } from './columns.ts';
import { searchRowKey } from './useSqlStream.ts';
import { useSearchZone } from './scopeLabels.ts';
import classes from './ResultGrid.module.css';
import { formatNumber } from '../../ui/number.ts';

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
  live = true,
  loading = false,
  freshKeys,
  empty,
  onOpen,
  onShowNew,
  onAtTopChange,
  queryOrdered = false,
}: Readonly<{
  rows: SearchRow[];
  /** The query has its own ORDER BY: the grid then keeps the server's order and offers no sort of its own. */
  queryOrdered?: boolean;
  /** The systems of the clusters in the result, for the columns each system adds. */
  systems: ReadonlySet<SearchSystem>;
  /** Property names added as columns. */
  added?: readonly string[];
  /** The key of the row the inspector shows. */
  openKey?: string | null;
  /** Rows that arrived and wait to be merged. */
  newCount: number;
  /** The search is still delivering rows: the pill says "new". Once it has ended it offers to load them. */
  live?: boolean;
  loading?: boolean;
  freshKeys?: ReadonlySet<string>;
  /** Says why there are no rows and what to do next. */
  empty: React.ReactNode;
  onOpen: (row: SearchRow) => void;
  onShowNew: () => void;
  onAtTopChange?: (atTop: boolean) => void;
}>) {
  const [zone] = useSearchZone();
  // Newest first, and a row with no timestamp last, however the clusters interleaved them. The sort is the grid's own, so
  // it is stated on the Time header; a query that orders its rows is shown as the server sent them.
  const [sort, setSort] = useState<string | undefined>('-time');
  const typed = useMemo(() => rows.some((r) => Boolean(r.jmsType)), [rows]);
  const columns = useMemo(() => searchColumns({ zone, systems, added, typed }), [zone, systems, added, typed]);
  const ordered = useMemo(() => {
    if (queryOrdered) return rows;
    return [...rows].sort((a, b) => {
      const x = a.timestamp || 0;
      const y = b.timestamp || 0;
      if (!x || !y) return (x ? 0 : 1) - (y ? 0 : 1);
      if (!sort) return 0;
      return sort === 'time' ? x - y : y - x;
    });
  }, [rows, sort, queryOrdered]);
  const untimed = useMemo(() => rows.filter((r) => !r.timestamp).length, [rows]);
  const frame = useRef<HTMLDivElement>(null);
  const showNew = () => {
    onShowNew();
    // The merged rows are at the top; the grid's scroller is the parent of the grid role.
    requestAnimationFrame(() => frame.current?.querySelector('[role="grid"]')?.parentElement?.scrollTo?.({ top: 0 }));
  };
  // Nothing to list: the state stands alone, without a column header and a Columns control over an empty box.
  if (rows.length === 0 && !loading) return <div className={classes.bare}>{empty}</div>;
  return (
    <div ref={frame} className={classes.frame}>
      <DataTable
        label="Messages found"
        storageKey="sql.search"
        // A few rows take their own height; a long result fills the zone and scrolls.
        height={ordered.length <= 10 ? { maxRows: 10 } : 'fill'}
        loading={loading}
        columns={columns}
        data={ordered}
        sort={queryOrdered ? undefined : sort}
        onSortChange={queryOrdered ? undefined : setSort}
        rowKey={searchRowKey}
        onRowClick={onOpen}
        empty={empty}
        rowClassName={(r) => {
          const key = searchRowKey(r);
          if (key === openKey) return classes.open;
          return freshKeys?.has(key) ? classes.fresh : undefined;
        }}
        onAtTopChange={onAtTopChange}
        // They stand with Columns on the line of the tabs, so new rows arriving never push the grid down, and the pill
        // never covers a row or the header.
        toolbar={{
          end: (
            <>
              {untimed > 0 && !queryOrdered ? (
                <span className={classes.untimed}>
                  {untimed === 1
                    ? '1 row has no time, listed last'
                    : `${formatNumber(untimed)} rows have no time, listed last`}
                </span>
              ) : null}
              {newCount > 0 ? (
                <Button size="compact-xs" radius="xl" className={classes.pill} onClick={showNew}>
                  {`${live ? '' : 'Load '}${formatNumber(newCount)} ${live ? 'new' : 'more'}`}
                </Button>
              ) : null}
            </>
          ),
        }}
      />
    </div>
  );
}
