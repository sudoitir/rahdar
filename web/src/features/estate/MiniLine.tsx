import classes from './Trends.module.css';

const WIDTH = 96;
const HEIGHT = 24;
const PAD = 2;

/**
 * A line without axes, for a row of a list. Every row of one list passes the same `max`, so lines can be compared; a
 * missing value (`null`) breaks the line and is never drawn as zero. It is decoration: the row's text carries the
 * figure.
 */
export function MiniLine({
  values,
  max,
  stroke = 'var(--as-chart-1)',
}: Readonly<{ values: (number | null)[]; max: number; stroke?: string }>) {
  const step = values.length > 1 ? (WIDTH - 2 * PAD) / (values.length - 1) : 0;
  const y = (v: number) => HEIGHT - PAD - (max > 0 ? (v / max) * (HEIGHT - 2 * PAD) : 0);
  let path = '';
  let pen = false;
  values.forEach((v, i) => {
    if (v === null) {
      pen = false;
      return;
    }
    path += `${pen ? 'L' : 'M'}${(PAD + i * step).toFixed(1)} ${y(v).toFixed(1)}`;
    pen = true;
  });
  return (
    <svg className={classes.mini} width={WIDTH} height={HEIGHT} viewBox={`0 0 ${WIDTH} ${HEIGHT}`} aria-hidden="true">
      <path d={path} fill="none" stroke={stroke} strokeWidth={1.5} strokeLinejoin="round" />
    </svg>
  );
}
