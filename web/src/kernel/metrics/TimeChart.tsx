import {
  useContext,
  useId,
  useMemo,
  useRef,
  useState,
  useSyncExternalStore,
  type KeyboardEvent,
  type MouseEvent,
  type PointerEvent,
} from 'react';
import { useElementSize } from '@mantine/hooks';

import { displayZone, instantOfWallClock, zoneSuffix } from '../time/timezone.ts';
import { formatInZone } from './axis.ts';
import { ChartCursorContext, chartCursor } from './chartCursor.ts';
import classes from './TimeChart.module.css';

export interface TimeSeries {
  key: string;
  /** Its name, said once at the end of its line, before its last value; empty where the title already says it. */
  label: string;
  /** Its last value in the page's own words, with the sign of a figure that is not exact. */
  end?: string;
  values: readonly (number | null)[];
  /** `strong` for the one the chart is about, `before` for the same measure in an earlier window. */
  weight: 'strong' | 'quiet' | 'before';
  /** Its colour among several that are equals, 1 to 5 (`--as-line-*`); a legend then names it. */
  line?: number;
}

/** A value the reader compares with: a line across the chart, named at its start. */
export interface ChartLimit {
  at: number;
  tone: 'warning' | 'danger';
  label: string;
}

/** Something that happened, marked on the time axis and told in the readout beside it. */
export interface ChartMoment {
  key: string;
  /** In ms. */
  at: number;
  /** An alert is a filled mark with a line up the chart; a change somebody made is an open one. */
  kind: 'alert' | 'change';
  tone?: 'warning' | 'danger';
  /** What it was, in words. */
  label: string;
  /** Opens its page: by a click on its mark, or by Enter while it is read. */
  open?: () => void;
}

const MARGIN = { top: 18, end: 80, bottom: 24 };
/** Around a chart without axes: the width of its line. */
const BARE = { top: 3, end: 3, bottom: 2 };
/** The room the figures of the value axis take, at least this and more where they are long. */
const AXIS = 40;
/** About how wide one character of a figure is on that axis. */
const FIGURE = 6.6;
/** The least distance between two names at the end of their lines. */
const NAME_GAP = 16;
/** The step of the hatch over a stretch with no samples. */
const HATCH = 6;
/** About how wide the words "no samples" are: a narrower gap has its hatch and no words. */
const NOTE = 66;
/** The space between a mark and its words. */
const MARK_GAP = 6;
/** About how wide one character of the words at a mark is. */
const LETTER = 6.2;
/** About how wide one character of a name at the end of its line is. */
const NAME_LETTER = 6.6;
/** The room the values beside the pointer need. */
const READOUT = 150;
/** A shorter drag is a click that slipped. */
const DRAG = 8;
/** The most values the readout lists: the largest. */
const READ = 8;
/** The most moments the readout tells: the ones nearest to it. */
const TOLD = 4;
/** How near to a mark the pointer reads it, and how near two marks are drawn as one. */
const NEAR = 7;

/** Round steps of 1, 2, 2.5 and 5 that cut a span in about `parts`. */
function ticksOf(min: number, max: number, parts: number): number[] {
  const raw = (max - min) / parts;
  const power = 10 ** Math.floor(Math.log10(raw));
  const step = power * ([1, 2, 2.5, 5, 10].find((m) => m * power >= raw) ?? 10);
  const out: number[] = [];
  for (let v = Math.ceil(min / step) * step; v <= max + step * 1e-6; v += step) out.push(v);
  return out;
}

const HOUR = 3_600_000;
const DAY = 24 * HOUR;
/** The steps of the time axis, from five minutes to a week. */
const TIME_STEPS = [HOUR / 12, HOUR / 6, HOUR / 3, HOUR / 2, HOUR, 2 * HOUR, 6 * HOUR, 12 * HOUR, DAY, 2 * DAY];
/** The room one time needs along the axis. */
const TIME_LABEL = 44;

/** The smallest step whose times stand clear of each other. Over more than two days that is a day: 12:00 says nothing. */
const timeStep = (span: number, width: number) =>
  TIME_STEPS.find((step) => (span <= 2 * DAY || step >= DAY) && (step / Math.max(1, span)) * width >= TIME_LABEL) ??
  7 * DAY;

/**
 * The moments of the time axis, cut on the clock of the zone they are written in, so a day starts at its own midnight
 * and an hour on the hour. Where the day changes the date stands in place of 00:00.
 */
function momentsOf(from: number, to: number, step: number): { ms: number; text: string }[] {
  const out: { ms: number; text: string }[] = [];
  // The wall clock is counted as if it were UTC, where every day has 24 hours.
  const start = Date.parse(`${formatInZone(from, 'YYYY-MM-DDTHH:mm:ss')}Z`);
  for (let wall = Math.floor(start / step) * step; ; wall += step) {
    const ms = instantOfWallClock(new Date(wall).toISOString().slice(0, 19))?.getTime() ?? Number.NaN;
    if (!(ms <= to)) return out;
    // A clock that goes forward skips an hour, and two readings of it then name one moment.
    if (ms < from || ms <= (out.at(-1)?.ms ?? -Infinity)) continue;
    // Noon is in the day on any clock; a midnight the clock skipped is not.
    out.push({ ms, text: wall % DAY === 0 ? formatInZone(ms + DAY / 2, 'D MMM') : formatInZone(ms, 'HH:mm') });
  }
}

/** Where the words of a mark at `x` stand: before it, after it where they would be cut at the start, whole in either case. */
function besideMark(x: number, words: string, width: number): { x: number; textAnchor: 'start' | 'end' } {
  const wide = words.length * LETTER;
  if (x - MARK_GAP >= wide) return { x: x - MARK_GAP, textAnchor: 'end' };
  if (x + MARK_GAP + wide <= width) return { x: x + MARK_GAP, textAnchor: 'start' };
  // Room on neither side: from the start, over the mark.
  return { x: 0, textAnchor: 'start' };
}

/** The last value there is, or null for a series with none. */
const lastOf = (values: readonly (number | null)[]) => values.filter((v): v is number => v !== null).at(-1) ?? null;

/** Whether a series ended before its chart did: its last value then says nothing about now. */
const stopped = (values: readonly (number | null)[]) => values.slice(-2).every((v) => v === null);

/** How a moment is written beside its values: with its day over more than one day, with seconds under short buckets. */
function momentPattern(span: number, bucket: number): string {
  const clock = bucket < 60_000 ? 'HH:mm:ss' : 'HH:mm';
  return span > DAY ? `D MMM ${clock}` : clock;
}

/** The runs of a series between its missing values: a gap is a gap in the line. */
function runsOf(values: readonly unknown[]): number[][] {
  const runs: number[][] = [];
  values.forEach((v, i) => {
    if (v == null) return;
    const last = runs.at(-1);
    if (last && last.at(-1) === i - 1) last.push(i);
    else runs.push([i]);
  });
  return runs;
}

/**
 * One measure over time, drawn to be read without a legend: each line is named at its end, the unit is in the title
 * the page gives it, the stretch with no samples is hatched and, where there is room, says so, and the moment the trouble began is marked.
 * The pointer reads the values of a moment, and so do the arrow keys, Home and End.
 *
 * A sample is known when its bucket closes, so the page passes the end of each bucket: a line then never bends before
 * what bent it.
 */
export function TimeChart({
  label,
  times,
  series,
  format,
  height,
  fromZero = false,
  mark,
  between,
  window,
  limits = [],
  named = true,
  bare = false,
  moments: happened = [],
  most,
  integral = false,
  onWindow,
}: Readonly<{
  /** Names the chart for a reader who does not see it. */
  label: string;
  /** When each value was known, in ms: the end of its bucket, and for a live value the moment it was read. */
  times: readonly number[];
  series: readonly TimeSeries[];
  format: (value: number) => string;
  height: number;
  /**
   * The axis starts at nothing, and what is under the lines is filled down to it: the one series of an amount, or, with
   * `between`, what both have in common. A tenth less then looks like a tenth less, and an even hour looks even.
   */
  fromZero?: boolean;
  /** When the trouble began, and what it was. */
  mark?: { at: number; label?: string };
  /** Fills the space between the first two series from `mark` on: what came in and did not go out. */
  between?: boolean;
  /** The first and the last moment of the time axis; without it, the first and the last of `times`. */
  window?: readonly [from: number, to: number];
  /** Drawn where the values come near them; a limit far above them would flatten what is there. */
  limits?: readonly ChartLimit[];
  /** `false` where a legend names the lines: no names at their ends. */
  named?: boolean;
  /** Only the line, for the course of a figure that is written beside it: no axes, no names, no limits. */
  bare?: boolean;
  /** What happened in this time. One outside the axis is not drawn. */
  moments?: readonly ChartMoment[];
  /** The top of the value axis, where charts beside each other share one. */
  most?: number;
  /** It counts what cannot be halved, so the axis names whole numbers only, even over averages. */
  integral?: boolean;
  /** Dragging over a stretch of the chart, or Shift with the arrows and then Enter, asks for that window. */
  onWindow?: (from: number, to: number) => void;
}>) {
  const { ref, width } = useElementSize();
  const [from, to] = window ?? [times[0] ?? 0, times.at(-1) ?? 1];
  // The zone is written after the axis, so without names there the margin is as wide as that.
  // As wide as the longest name with its value, and no more than a chart can give.
  const longest = Math.max(
    0,
    ...series
      .filter((s) => s.weight !== 'before')
      .map((s) => `${s.label} ${s.end ?? format(lastOf(s.values) ?? 0)}`.length * NAME_LETTER),
  );
  const margin = bare
    ? BARE
    : {
        ...MARGIN,
        end: named ? Math.min(140, Math.max(MARGIN.end, 12 + longest)) : 12 + zoneSuffix(to).length * FIGURE,
      };
  const shared = useContext(ChartCursorContext);
  const [own] = useState(chartCursor);
  const cursor = shared ?? own;
  // The sample nearest to the shared moment: a chart is drawn again only when that is another one.
  const at = useSyncExternalStore(cursor.listen, () => {
    const ms = cursor.at();
    if (ms === null || times.length === 0) return null;
    return times.reduce((best, t, i) => (Math.abs(t - ms) < Math.abs(times[best] - ms) ? i : best), 0);
  });
  const setAt = (i: number | null) => cursor.move(i === null ? null : times[i]);
  // Only the chart that is read says so aloud.
  const [reading, setReading] = useState(false);
  const [drag, setDrag] = useState<readonly [from: number, to: number] | null>(null);
  const pressed = useRef<number | null>(null);
  const dragged = useRef(false);
  const clip = useId();
  const known = series.flatMap((s) => s.values.filter((v): v is number => v !== null));
  const near = (bare ? [] : limits).filter((limit) => limit.at <= 2 * Math.max(...known));
  const highest = most ?? Math.max(...known, ...near.map((limit) => limit.at));
  const low = fromZero ? Math.min(0, ...known) : Math.min(...known);
  // With nothing but zeros, or one even value, the axis still has a height.
  const high = highest > low ? highest : low + (Math.abs(low) || 1);
  const pad = (high - low) * (fromZero ? 0.06 : 0.18);
  const [min, max] = [fromZero && low === 0 ? 0 : low - pad, high + pad];
  const whole = integral || known.every(Number.isInteger);
  // Between one consumer and two there is none.
  const values = known.length > 0 && !bare ? ticksOf(min, max, 4).filter((v) => !whole || Number.isInteger(v)) : [];
  const start = bare ? BARE.end : Math.max(AXIS, ...values.map((v) => format(v).length * FIGURE + 8));
  const inner = {
    w: Math.max(0, width - start - margin.end),
    h: height - margin.top - margin.bottom,
  };
  const x = (ms: number) => start + ((ms - from) / Math.max(1, to - from)) * inner.w;
  const y = (v: number) => margin.top + (1 - (v - min) / Math.max(1e-9, max - min)) * inner.h;
  const point = (values: readonly (number | null)[], i: number) =>
    `${x(times[i]).toFixed(1)} ${y(values[i] ?? 0).toFixed(1)}`;
  const line = (values: readonly (number | null)[]) =>
    runsOf(values)
      // One sample between two gaps is a line of no length, which its round ends draw as a dot.
      .map((run) => `M${run.map((i) => point(values, i)).join('L')}${run.length === 1 ? 'h0' : ''}`)
      .join('');
  const area = (values: readonly (number | null)[]) =>
    runsOf(values)
      .map(
        (run) =>
          `M${x(times[run[0]]).toFixed(1)} ${y(0)}L${run.map((i) => point(values, i)).join('L')}L${x(times[run.at(-1)!]).toFixed(1)} ${y(0)}Z`,
      )
      .join('');
  const [first, second] = series;
  // Only where both were sampled: a missing value is not a rate of nothing.
  const lost =
    between && first && second && mark
      ? runsOf(times.map((ms, i) => (ms >= mark.at && first.values[i] != null && second.values[i] != null ? ms : null)))
          .map(
            (run) =>
              `M${run.map((i) => point(first.values, i)).join('L')}L${[...run]
                .reverse()
                .map((i) => point(second.values, i))
                .join('L')}Z`,
          )
          .join('')
      : '';
  // With two series the body is what went out; the patch over it is what came in and did not.
  const body = between ? second : first;
  // The stretches nobody sampled: between two samples, before the first one and after the last. The newest bucket is
  // still filling, so one missing value at the end is not a gap yet.
  const sampled = runsOf(times.map((ms, i) => (series.some((s) => s.values[i] != null) ? ms : null)));
  const gaps = sampled.slice(1).map((run, i): [number, number] => [times[sampled[i].at(-1)!], times[run[0]]]);
  const [earliest, latest] = [sampled[0]?.[0] ?? 0, sampled.at(-1)?.at(-1) ?? 0];
  if (earliest > 0) gaps.unshift([from, times[earliest]]);
  if (latest < times.length - 2) gaps.push([times[latest], to]);
  const step = timeStep(to - from, inner.w);
  const zone = displayZone();
  // Reading a zone's clock is slow, and the pointer draws the chart again at every move.
  // oxlint-disable-next-line react-hooks/exhaustive-deps -- the moments are written in the display zone
  const moments = useMemo(() => momentsOf(from, to, step), [from, to, step, zone]);

  const marks = (bare ? [] : happened).filter((m) => m.at >= from && m.at <= to).sort((a, b) => a.at - b.at);
  // Marks that would lie on each other are one, as bad as the worst of them.
  const drawn: ChartMoment[] = [];
  for (const m of marks) {
    const last = drawn.at(-1);
    if (last?.kind === m.kind && x(m.at) - x(last.at) < NEAR) {
      if (m.tone && last.tone !== 'danger') drawn[drawn.length - 1] = { ...last, tone: m.tone };
    } else drawn.push(m);
  }
  const base = margin.top + inner.h;
  const nearest = (ms: number) =>
    times.reduce((best, t, i) => (Math.abs(t - ms) < Math.abs(times[best] - ms) ? i : best), 0);
  // Each is told with the sample nearest to it, so that the keyboard reaches every one, and with those it is drawn beside.
  const told =
    at === null
      ? []
      : marks
          .filter((m) => nearest(m.at) === at || Math.abs(x(m.at) - x(times[at])) <= NEAR)
          .sort((a, b) => Math.abs(a.at - times[at]) - Math.abs(b.at - times[at]));

  // The names at the ends of the lines, pushed apart where the lines end together.
  const names = (named && !bare ? series : [])
    .filter((s) => s.weight !== 'before')
    .flatMap((s) => {
      const last = lastOf(s.values);
      return last === null ? [] : [{ s, at: y(last) }];
    })
    .sort((a, b) => a.at - b.at);
  names.forEach((name, i) => {
    const before = names[i - 1];
    if (before && name.at - before.at < NAME_GAP) {
      const middle = (name.at + before.at) / 2;
      before.at = middle - NAME_GAP / 2;
      name.at = middle + NAME_GAP / 2;
    }
  });
  // None stands lower than the axis: under it are the times.
  let floor = margin.top + inner.h;
  for (const name of [...names].reverse()) {
    name.at = Math.min(name.at, floor);
    floor = name.at - NAME_GAP;
  }

  const momentAt = (event: PointerEvent<SVGSVGElement>) => {
    const box = event.currentTarget.getBoundingClientRect();
    const ms = from + ((event.clientX - box.left - start) / Math.max(1, inner.w)) * (to - from);
    return Math.min(to, Math.max(from, ms));
  };
  const move = (event: PointerEvent<SVGSVGElement>) => {
    const ms = momentAt(event);
    setReading(true);
    cursor.move(ms);
    if (pressed.current === null) return;
    const far = Math.abs(x(ms) - x(pressed.current)) >= DRAG;
    setDrag(far ? [Math.min(ms, pressed.current), Math.max(ms, pressed.current)] : null);
  };
  const down = (event: PointerEvent<SVGSVGElement>) => {
    if (!onWindow || event.button !== 0 || event.pointerType === 'touch') return;
    dragged.current = false;
    pressed.current = momentAt(event);
    event.currentTarget.setPointerCapture?.(event.pointerId);
  };
  const choose = () => {
    pressed.current = null;
    if (!drag) return;
    dragged.current = true;
    setDrag(null);
    onWindow?.(...drag);
  };
  /** The mark under the pointer, which is by the axis and not anywhere in the chart. */
  const markAt = (event: MouseEvent<SVGSVGElement>) => {
    const box = event.currentTarget.getBoundingClientRect();
    if (Math.abs(event.clientY - box.top - base) > NEAR + 3) return undefined;
    const ms = from + ((event.clientX - box.left - start) / Math.max(1, inner.w)) * (to - from);
    return marks
      .filter((m) => m.open && Math.abs(x(m.at) - x(ms)) <= NEAR + 3)
      .sort((a, b) => Math.abs(a.at - ms) - Math.abs(b.at - ms))[0];
  };
  const leave = () => {
    if (pressed.current !== null) return;
    setReading(false);
    setAt(null);
  };

  const press = (event: KeyboardEvent<SVGSVGElement>) => {
    const last = times.length - 1;
    const to: Record<string, number | null> = {
      ArrowLeft: Math.max(0, (at ?? last + 1) - 1),
      ArrowRight: Math.min(last, (at ?? last - 1) + 1),
      Home: 0,
      End: last,
      Escape: null,
    };
    if (event.key === 'Enter' && drag) {
      event.preventDefault();
      choose();
      return;
    }
    const opened = event.key === 'Enter' ? told.find((m) => m.open) : undefined;
    if (opened) {
      event.preventDefault();
      opened.open?.();
      return;
    }
    if (!(event.key in to) || (event.key === 'Escape' && at === null)) return;
    event.preventDefault();
    const next = to[event.key];
    setReading(next !== null);
    setAt(next);
    if (!onWindow || !event.shiftKey || next === null) {
      pressed.current = null;
      setDrag(null);
      return;
    }
    // The stretch grows from where Shift was first held.
    const anchor = pressed.current ?? times[at ?? last];
    pressed.current = anchor;
    setDrag(times[next] === anchor ? null : [Math.min(anchor, times[next]), Math.max(anchor, times[next])]);
  };
  // What the readout lists: every line with its value, the largest first where they are many.
  const read = at === null ? [] : series.filter((s) => s.label || series.length === 1);
  const listed =
    at !== null && read.length > READ
      ? [...read].sort((a, b) => (b.values[at] ?? -Infinity) - (a.values[at] ?? -Infinity)).slice(0, READ)
      : read;
  const pattern = momentPattern(to - from, times.length > 1 ? times[1] - times[0] : HOUR);

  return (
    <div ref={ref} className={classes.root} style={{ blockSize: known.length > 0 ? height : undefined }}>
      {width > 0 && known.length > 0 ? (
        <svg
          width={width}
          height={height}
          role="img"
          aria-label={label}
          aria-keyshortcuts={onWindow ? 'Shift+ArrowLeft Shift+ArrowRight Enter' : undefined}
          data-window={onWindow ? '' : undefined}
          onPointerMove={move}
          onPointerDown={down}
          onPointerUp={choose}
          onClick={(event) => {
            // The click that ends a drag is not one on what lies under it.
            if (!dragged.current) markAt(event)?.open?.();
            dragged.current = false;
          }}
          onPointerLeave={leave}
          onPointerCancel={() => {
            pressed.current = null;
            setDrag(null);
          }}
          tabIndex={0}
          onKeyDown={press}
          onBlur={() => {
            pressed.current = null;
            setDrag(null);
            setReading(false);
            setAt(null);
          }}
        >
          <clipPath id={clip}>
            <rect x={start} y={0} width={inner.w + 2} height={height} />
          </clipPath>
          <pattern id={`${clip}-hatch`} width={HATCH} height={HATCH} patternUnits="userSpaceOnUse">
            <path d={`M0 ${HATCH}L${HATCH} 0`} className={classes.hatch} />
          </pattern>
          {values.map((v) => (
            <g key={v}>
              <line x1={start} x2={start + inner.w} y1={y(v)} y2={y(v)} className={classes.grid} />
              <text x={0} y={y(v) + 4} className={classes.tick}>
                {format(v)}
              </text>
            </g>
          ))}
          {/* A moment at the very end would run into the zone written after the axis. */}
          {(bare ? [] : moments)
            .filter(({ ms }) => x(ms) <= start + inner.w - 12)
            .map(({ ms, text }) => (
              <text key={ms} x={x(ms)} y={height - 4} textAnchor="middle" className={classes.tick}>
                {text}
              </text>
            ))}
          <text x={start + inner.w + 8} y={height - 4} className={classes.tick}>
            {bare ? '' : zoneSuffix(to)}
          </text>
          {gaps.map(([a, b]) => (
            <rect key={a} x={x(a)} y={margin.top} width={x(b) - x(a)} height={inner.h} fill={`url(#${clip}-hatch)`} />
          ))}
          {near.map((limit) => (
            <g key={`${limit.tone}-${limit.at}`}>
              <line
                x1={start}
                x2={start + inner.w}
                y1={y(limit.at)}
                y2={y(limit.at)}
                data-tone={limit.tone}
                className={classes.limit}
              />
              <text x={start + 4} y={y(limit.at) - 4} data-tone={limit.tone} className={classes.limitLabel}>
                {limit.label}
              </text>
            </g>
          ))}
          {drag ? (
            <rect
              x={x(drag[0])}
              y={margin.top}
              width={x(drag[1]) - x(drag[0])}
              height={inner.h}
              className={classes.drag}
            />
          ) : null}
          <g clipPath={`url(#${clip})`}>
            {fromZero && body && !body.line ? <path d={area(body.values)} className={classes.area} /> : null}
            {lost ? <path d={lost} className={classes.lost} /> : null}
            {[...series].reverse().map((s) => (
              <path key={s.key} d={line(s.values)} data-weight={s.weight} data-line={s.line} className={classes.line} />
            ))}
          </g>
          {gaps
            .filter(([a, b]) => !bare && x(b) - x(a) >= NOTE)
            .map(([a, b]) => (
              <text
                key={a}
                x={(x(a) + x(b)) / 2}
                y={margin.top + inner.h - 8}
                textAnchor="middle"
                className={classes.gapLabel}
              >
                no samples
              </text>
            ))}
          {drawn.map((m) => (
            <g key={m.key} data-moment={m.kind} data-tone={m.tone} className={classes.moment}>
              {m.kind === 'alert' ? <line x1={x(m.at)} x2={x(m.at)} y1={margin.top} y2={base} /> : null}
              {m.kind === 'alert' ? (
                <path d={`M${x(m.at)} ${base - 5}l5.5 9.5h-11Z`} />
              ) : (
                <path d={`M${x(m.at)} ${base - 4.5}l4.5 4.5l-4.5 4.5l-4.5 -4.5Z`} />
              )}
            </g>
          ))}
          {mark ? (
            <g>
              <line x1={x(mark.at)} x2={x(mark.at)} y1={0} y2={margin.top + inner.h} className={classes.mark} />
              {mark.label ? (
                <text {...besideMark(x(mark.at), mark.label, width)} y={11} className={classes.markLabel}>
                  {mark.label}
                </text>
              ) : null}
            </g>
          ) : null}
          {names.map(({ s, at: top }) => (
            <text key={s.key} x={start + inner.w + 8} y={top + 4} data-weight={s.weight} className={classes.name}>
              {s.label ? <tspan className={classes.word}>{s.label} </tspan> : null}
              {/* A line that ended before the window did has no figure for now. */}
              {s.end ?? (stopped(s.values) ? '' : format(lastOf(s.values)!))}
            </text>
          ))}
          {at !== null && times[at] !== undefined ? (
            <g>
              <line
                x1={x(times[at])}
                x2={x(times[at])}
                y1={margin.top}
                y2={margin.top + inner.h}
                className={classes.cross}
              />
              {series.map((s) =>
                s.values[at] == null ? null : (
                  <circle
                    key={s.key}
                    cx={x(times[at])}
                    cy={y(s.values[at]!)}
                    r={3}
                    data-line={s.line}
                    className={classes.dot}
                  />
                ),
              )}
            </g>
          ) : null}
        </svg>
      ) : null}
      {known.length === 0 ? <p className={classes.none}>No samples</p> : null}
      <div aria-live="polite">
        {reading && at !== null && times[at] !== undefined ? (
          <div
            className={classes.readout}
            style={
              // Words are longer than values, so they go to the side that has the room.
              told.length > 0 && x(times[at]) > width / 2
                ? { insetInlineEnd: width - x(times[at]) + 10 }
                : {
                    insetInlineStart:
                      told.length > 0 ? x(times[at]) + 10 : Math.min(x(times[at]) + 10, width - READOUT),
                  }
            }
          >
            <b>{formatInZone(times[at], pattern)}</b>
            {listed.map((s) => (
              <span key={s.key}>
                {s.line ? <i data-line={s.line} className={classes.swatch} /> : null}
                {series.length > 1 ? `${s.label} ` : ''}
                {s.values[at] == null ? 'no sample' : format(s.values[at]!)}
              </span>
            ))}
            {read.length > listed.length ? <span>and {read.length - listed.length} more</span> : null}
            {told.length > 0 ? (
              <ul className={classes.told}>
                {told.slice(0, TOLD).map((m) => (
                  <li key={m.key} data-moment={m.kind} data-tone={m.tone}>
                    {m.label}
                  </li>
                ))}
                {told.length > TOLD ? <li>and {told.length - TOLD} more</li> : null}
              </ul>
            ) : null}
          </div>
        ) : null}
      </div>
    </div>
  );
}
