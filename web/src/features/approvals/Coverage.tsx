import { Anchor } from '@mantine/core';
import { Link } from '@tanstack/react-router';

import type { Places, Policy } from './api.ts';
import { policyPath } from './columns.tsx';
import type { Row } from './actions.ts';
import { coverage, namesHidden, namesOther, sameCell, type Cell } from './coverage.ts';
import classes from './Coverage.module.css';
import { KINDS } from './policy.ts';

/** Changes to approvals themselves are held as soon as there is a policy, whatever the policies say. */
const ROWS: readonly { value: Row; label: string }[] = KINDS.filter(({ value }) => value !== 'GATE_INTEGRITY');
const OTHER = { value: 'OTHER', label: 'Other actions' } as const;
const WORD = { all: 'Held', part: 'Partly held', none: 'Runs at once' } as const;

function Holding({ cell, span }: Readonly<{ cell: Cell; span: number }>) {
  return (
    <td className={classes.cell} data-held={cell.held} colSpan={span}>
      <div className={classes.inner}>
        <span className={classes.word}>{WORD[cell.held]}</span>
        {cell.by.map(({ policy, limit }) => (
          <span key={policy.id} className={classes.by}>
            <Anchor component={Link} to={policyPath(policy.id)} size="xs">
              {policy.name}
            </Anchor>
            {limit && cell.held === 'part' ? <span className={classes.limit}>{limit}</span> : null}
          </span>
        ))}
      </div>
    </td>
  );
}

/** The cells of a row, with neighbours that say the same as one. */
function joined(cells: readonly Cell[]): { cell: Cell; span: number }[] {
  const row: { cell: Cell; span: number }[] = [];
  for (const cell of cells) {
    const last = row.at(-1);
    if (last && sameCell(last.cell, cell)) last.span += 1;
    else row.push({ cell, span: 1 });
  }
  return row;
}

/** Which changes wait for a second person and which run at once, by kind and place. A gap is seen at a glance. */
export function Coverage({ policies, places }: Readonly<{ policies: readonly Policy[]; places: Places }>) {
  const rows = namesOther(policies) ? [...ROWS, OTHER] : ROWS;
  const columns = coverage(
    policies,
    places,
    rows.map(({ value }) => value),
  );
  return (
    <div>
      <table className={classes.grid} aria-label="What waits for a second person">
        <thead>
          <tr>
            <td />
            {columns.map((column) => (
              <th key={column.id} scope="col">
                {column.name}
              </th>
            ))}
          </tr>
        </thead>
        <tbody>
          {rows.map((kind) => (
            <tr key={kind.value}>
              <th scope="row">{kind.label}</th>
              {joined(columns.map((column) => column.cells[kind.value])).map(({ cell, span }, i) => (
                <Holding key={columns[i].id} cell={cell} span={span} />
              ))}
            </tr>
          ))}
        </tbody>
      </table>
      <p className={classes.note}>
        Changes to approvals always wait. Revoking an API key, ending sessions and checking a cluster again never do.
      </p>
      {namesHidden(policies, places) ? (
        <p className={classes.note}>A policy names a cluster or environment that is gone or that you cannot see.</p>
      ) : null}
    </div>
  );
}
