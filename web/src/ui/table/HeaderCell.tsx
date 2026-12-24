import type { CSSProperties, PointerEvent, ReactNode } from 'react';
import { IconArrowDown, IconArrowUp } from '@tabler/icons-react';

import type { Column } from './columns.ts';
import { columnSpec } from './measurement.ts';
import type { HeaderSorting } from './sort.ts';
import classes from './DataTable.module.css';

/** The `aria-sort` of a column: none when it cannot sort, else which way it sorts now. */
function ariaSortOf(sorting: HeaderSorting | null): 'ascending' | 'descending' | 'none' | undefined {
  if (!sorting) return undefined;
  if (!sorting.active) return 'none';
  return sorting.desc ? 'descending' : 'ascending';
}

interface HeaderCellProps<T> {
  /** A `div` with the `columnheader` role in the grid, a native `th` in the static table. */
  as: 'div' | 'th';
  column: Column<T>;
  /** The column that names the row: it starts on the table's start edge whatever it holds, a number too. */
  first: boolean;
  /** Null when the column cannot sort here. */
  sorting: HeaderSorting | null;
  onSort: () => void;
  /** The grid's resize handle and its fit-to-content double-click; the static table has neither. */
  resize?: { onStart: (e: PointerEvent<HTMLElement>) => void; onFit: () => void };
  /** Where the cell is in the grid's focus model, and its 1-based `aria-colindex`. */
  grid?: { col: number; index: number };
  className?: string;
  /** Where a column that stays in view starts; `edge` on the last of them. */
  pin?: { style: CSSProperties | undefined; edge: boolean };
}

/** A column's header cell, shared by both renderers: its name or sort button, and the border handle that resizes it. */
export function HeaderCell<T>({
  as: Tag,
  column,
  first,
  sorting,
  onSort,
  resize,
  grid,
  className,
  pin,
}: Readonly<HeaderCellProps<T>>) {
  const alignEnd = columnSpec(column).alignEnd && !first;
  // An end-aligned column's mark leads its name, so the name ends where the figures below it end.
  let arrow: ReactNode = null;
  if (sorting?.active) arrow = sorting.desc ? <IconArrowDown size="1em" /> : <IconArrowUp size="1em" />;
  const mark = (
    <span aria-hidden="true" className={classes.sortMark}>
      {arrow}
    </span>
  );
  const label = column.head ?? column.short ?? column.header;
  const name = sorting ? (
    <button
      type="button"
      className={classes.sortButton}
      aria-label={column.short ? `${column.short} (${column.header})` : undefined}
      onClick={onSort}
    >
      {alignEnd ? mark : null}
      {label}
      {alignEnd ? null : mark}
    </button>
  ) : (
    label
  );
  return (
    <Tag
      {...(Tag === 'div' ? { role: 'columnheader' } : { scope: 'col' })}
      aria-label={column.short || column.head ? column.header : undefined}
      aria-sort={ariaSortOf(sorting)}
      aria-colindex={grid?.index}
      aria-description={resize ? 'Ctrl+Shift+Left or Right resizes this column.' : undefined}
      style={pin?.style}
      data-pin-edge={pin?.edge || undefined}
      data-grid-col={grid?.col}
      data-end={alignEnd || undefined}
      data-wrap={column.wrap || undefined}
      title={column.description}
      className={[classes.cell, classes.headCell, className].filter(Boolean).join(' ')}
    >
      {name}
      {resize ? (
        // A pointer affordance for what Ctrl+Shift+Arrow does from the keyboard.
        <span
          aria-hidden="true"
          className={classes.resizeHandle}
          onPointerDown={resize.onStart}
          onDoubleClick={(e) => {
            e.stopPropagation();
            resize.onFit();
          }}
          onClick={(e) => e.stopPropagation()}
        />
      ) : null}
    </Tag>
  );
}
