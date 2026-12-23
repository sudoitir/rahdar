import { VisuallyHidden } from '@mantine/core';

import { formatCompact, formatNumber } from '../../ui/number.ts';
import classes from './Holds.module.css';
import { everyMonth } from './holds.ts';

export interface MonthRows {
  /** A month in UTC, as `2026-03`: how the trail is stored, and deleted. */
  month: string;
  rows: number;
  /** How many of them go; drawn first and in the colour of loss. */
  lost?: number;
}

const NAMES = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];

/** With this many months or fewer, each has its figure and its name. */
const ROOMY = 12;

function nameOf(month: string, withYear: boolean): string {
  const [year, number] = month.split('-');
  return withYear ? `${NAMES[Number(number) - 1]} ${year}` : NAMES[Number(number) - 1];
}

/** How many records of each month: a bar a month, the empty ones too, so a gap shows. */
export function MonthBars({ label, months }: Readonly<{ label: string; months: readonly MonthRows[] }>) {
  const all = everyMonth(months);
  if (all.length === 0) return null;
  const most = Math.max(...months.map(({ rows }) => rows), 1);
  const roomy = all.length <= ROOMY;
  return (
    <figure className={classes.months} aria-label={label}>
      <div className={classes.bars} aria-hidden data-roomy={roomy || undefined}>
        {all.map(({ month, found }, i) => {
          const rows = found?.rows ?? 0;
          const lost = found?.lost ?? 0;
          return (
            <div key={month} className={classes.month} title={`${nameOf(month, true)}: ${formatNumber(rows)}`}>
              {roomy && rows > 0 ? <span className={classes.monthRows}>{formatCompact(rows)}</span> : null}
              <span
                className={classes.bar}
                data-none={rows === 0 || undefined}
                style={{ blockSize: `${(rows / most) * 4}rem` }}
              >
                {lost > 0 ? <span className={classes.lost} style={{ blockSize: `${(lost / rows) * 100}%` }} /> : null}
              </span>
              {roomy ? (
                <span className={classes.monthName}>
                  {nameOf(month, false)}
                  {i === 0 || month.endsWith('-01') ? <span>{month.slice(0, 4)}</span> : null}
                </span>
              ) : null}
            </div>
          );
        })}
      </div>
      {roomy ? null : (
        <div className={classes.ends} aria-hidden>
          <span>{nameOf(all[0].month, true)}</span>
          <span>{nameOf(all[all.length - 1].month, true)}</span>
        </div>
      )}
      <VisuallyHidden>
        <ul>
          {months.map(({ month, rows, lost }) => (
            <li key={month}>
              {nameOf(month, true)}: {formatNumber(rows)}
              {lost === undefined ? '' : `, ${formatNumber(lost)} deleted`}
            </li>
          ))}
        </ul>
      </VisuallyHidden>
      <figcaption className={classes.caption}>
        Months in UTC
        {months.some(({ lost }) => lost) ? (
          <>
            <span data-of="lost">Deleted next</span>
            <span data-of="stays">Stays for now</span>
          </>
        ) : null}
      </figcaption>
    </figure>
  );
}
