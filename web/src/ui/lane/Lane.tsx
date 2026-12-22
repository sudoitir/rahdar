import { useId, useState } from 'react';
import { useElementSize } from '@mantine/hooks';

import classes from './Lane.module.css';
import { fillOf, LANE_STEPS, overflows, roadsOf } from './scale.ts';
import { channelPath } from './shape.ts';
import { formatNumber } from '../number.ts';

/** Colour is only for what is wrong; a lane that works, however busy, is quiet. */
export type LaneTone = 'quiet' | 'warning' | 'danger';

/**
 * How the far end of the lane stands: `open` while something consumes, `cut` when nothing does, `paused` when an
 * operator closed it.
 */
export type LaneExit = 'open' | 'cut' | 'paused';

/** What a lane carries. `null` for a rate is "the system does not report one", which is drawn as such and never as 0. */
export interface LaneReading {
  waiting: number | null;
  arriving: number | null;
  leaving: number | null;
  exit: LaneExit;
  tone: LaneTone;
}

/** One amount and whose it is. */
export interface LaneLoad {
  key: string;
  waiting: number;
  name: string;
}

/** The part of a lane's total that needs the operator. */
export interface LanePart extends LaneLoad {
  tone: LaneTone;
}

export interface LaneGeometry {
  width: number;
  height: number;
  /** The length of the arriving and of the leaving road; 0 draws the channel alone. */
  road: number;
  /** The space between a road and the channel: the mark's own cut. */
  cut: number;
}

const ROW: LaneGeometry = { width: 208, height: 16, road: 40, cut: 3 };

/** From this height a lane is drawn large: heavier edges. */
const TALL = 30;
/** From this height a load has room for the name of its owner. */
const NAMED = 20;

/** A road: as heavy as its rate, a hairline at rest, dots where the system reports no rate. */
function Road({
  x,
  length,
  h,
  rate,
  weight,
}: Readonly<{ x: number; length: number; h: number; rate: number | null; weight: number }>) {
  if (length <= 0) return null;
  if (rate === null) {
    return <line x1={x + 1} x2={x + length} y1={h / 2} y2={h / 2} className={classes.unreported} />;
  }
  if (rate <= 0) return <line x1={x} x2={x + length} y1={h / 2} y2={h / 2} className={classes.rest} />;
  const size = Math.max(1.5, weight * (h - 1));
  return <rect x={x} y={(h - size) / 2} width={length} height={size} className={classes.road} />;
}

/** The far end: the leaving road, a wall with the road broken off behind it, or a closed gate. */
function Exit({ g, reading, weight }: Readonly<{ g: LaneGeometry; reading: LaneReading; weight: number }>) {
  const x = g.width - g.road;
  const bar = g.height > TALL ? 4 : 2.5;
  if (reading.exit === 'paused') {
    return (
      <>
        <rect x={x} y={0} width={bar} height={g.height} className={classes.gate} />
        <rect x={x + bar * 2} y={0} width={bar} height={g.height} className={classes.gate} />
      </>
    );
  }
  if (reading.exit === 'cut' && reading.waiting !== 0) {
    // A dead end: the wall closes the channel itself and stands proud of it, and the road goes on only after a hole.
    const over = g.height > TALL ? 4 : 2;
    return (
      <>
        <rect
          x={x - g.cut - 1}
          y={-over}
          width={bar + 1}
          height={g.height + over * 2}
          data-tone={reading.tone}
          className={classes.wall}
        />
        <line x1={x + g.road * 0.5} x2={g.width} y1={g.height / 2} y2={g.height / 2} className={classes.rest} />
      </>
    );
  }
  return <Road x={x} length={g.road} h={g.height} rate={reading.leaving} weight={weight} />;
}

const figure = formatNumber;

/** About how wide words are at the size they are written on a load, with the room they need at both ends. */
const widthOf = (words: string) => words.length * 6.4 + 18;

/** Where the name of a load starts, past its edge. */
const INDENT = 10;

/** How far the name and the figure of a load reach from its edge; nothing where it has no room for them. */
function wordsOn(load: LanePart | undefined, height: number, length: number): { reach: number } | null {
  if (!load || height < NAMED) return null;
  const reach = widthOf(`${load.name} ${figure(load.waiting)}`);
  return reach < length ? { reach } : null;
}

/** One amount, measured from the exit to its own mark on the scale: a light body, and the edge that says how much it is. */
function Load({
  x,
  w,
  height,
  waiting,
  tone,
}: Readonly<{ x: number; w: number; height: number; waiting: number; tone: LaneTone }>) {
  const clip = useId();
  const length = Math.max(2, fillOf(waiting) * w);
  const at = x + w - length;
  const tail = Math.min(length, height > TALL ? 4 : 2.5);
  return (
    <>
      <rect x={at} y={0} width={length} height={height} data-tone={tone} className={classes.load} />
      {tone === 'quiet' ? null : (
        <>
          <clipPath id={clip}>
            <rect x={at} y={0} width={length} height={height} />
          </clipPath>
          {/* The outline that holds 3:1 for a fill that is light enough to read as amber. */}
          <path d={channelPath(x, w, height)} clipPath={`url(#${clip})`} data-tone={tone} className={classes.edge} />
        </>
      )}
      <rect x={at} y={0} width={tail} height={height} data-tone={tone} className={classes.tail} />
    </>
  );
}

/**
 * The lane: messages arrive, wait, leave. The arriving and the leaving stroke are as heavy as their rates, the channel
 * between them fills from its exit with what waits, one step for every power of ten (`scale.ts`), and the gaps between
 * the three are the cut of the mark. With nothing waiting there is no channel: the road runs straight through.
 *
 * A lane is never shared out: `part` is drawn inside the total and measured from the exit like the total itself, so
 * every edge reads its own amount on the one scale, and a subscription is as long here as in a lane of its own.
 * `label` says the whole reading, because the picture alone says it only to the eye.
 */
export function Lane({
  reading,
  label,
  part,
  geometry = ROW,
}: Readonly<{
  reading: LaneReading;
  label: string;
  /** The one subscription in the total that needs the operator. */
  part?: LanePart;
  geometry?: LaneGeometry;
}>) {
  const clip = useId();
  const { width, height, road, cut } = geometry;
  const x = road > 0 ? road + cut : 0;
  const w = Math.max(0, width - 2 * x);
  const total = reading.waiting ?? 0;
  const roads = roadsOf(reading.arriving, reading.leaving);
  const length = part ? fillOf(part.waiting) * w : 0;
  const tail = x + w - length;
  const named = wordsOn(part, height, length);
  // A step beside the edge of a load would split it in two, and leaves it whole.
  const edges = [total, part?.waiting ?? 0].map((amount) => x + w - fillOf(amount) * w);
  const steps = LANE_STEPS.slice(1, -1)
    .map((_, i) => x + w - ((i + 1) / (LANE_STEPS.length - 1)) * w)
    .filter((at) => edges.every((edge) => Math.abs(at - edge - 1.5) > 3));
  return (
    <svg
      className={classes.lane}
      width={width}
      height={height}
      viewBox={`0 0 ${width} ${height}`}
      role="img"
      aria-label={label}
    >
      <Road x={0} length={road} h={height} rate={reading.arriving} weight={roads.arriving} />
      {total > 0 ? (
        <>
          <clipPath id={clip}>
            <path d={channelPath(x, w, height)} />
          </clipPath>
          <path d={channelPath(x, w, height)} className={classes.bed} />
          <g clipPath={`url(#${clip})`}>
            <Load x={x} w={w} height={height} waiting={total} tone={reading.tone} />
            {part && part.waiting > 0 ? (
              <Load x={x} w={w} height={height} waiting={part.waiting} tone={part.tone} />
            ) : null}
            {/* The steps are cut through bed and load alike, so they can be counted, but never through a name. */}
            {steps.map((at) =>
              named && at > tail && at < tail + named.reach ? null : (
                <line key={at} x1={at} x2={at} y1={0} y2={height} className={classes.step} />
              ),
            )}
            {named ? (
              <text x={tail + INDENT} y={height / 2 + 4} data-tone={part?.tone} className={classes.name}>
                {part?.name}
                <tspan className={classes.amount}> {figure(part?.waiting ?? 0)}</tspan>
              </text>
            ) : null}
            {overflows(total) ? (
              <path d={`M${x + 6} 0l-4 ${height}m8 0l4 -${height}`} className={classes.open} />
            ) : null}
          </g>
        </>
      ) : (
        <line
          x1={road > 0 ? road : 0}
          x2={road > 0 ? width - road : width}
          y1={height / 2}
          y2={height / 2}
          className={reading.waiting === null ? classes.unreported : classes.rest}
        />
      )}
      <Exit g={geometry} reading={reading} weight={roads.leaving} />
    </svg>
  );
}

/** A lane as wide as its place. With `holds`, the pointer brings up what the total is made of, the largest first. */
export function WideLane({
  height,
  road,
  holds,
  ...lane
}: Readonly<{
  reading: LaneReading;
  label: string;
  part?: LanePart;
  height: number;
  road: number;
  holds?: readonly LaneLoad[];
}>) {
  const { ref, width } = useElementSize();
  const [pointed, setPointed] = useState(false);
  const cut = height > TALL ? 4 : 3;
  return (
    <div
      ref={ref}
      className={classes.wide}
      style={{ blockSize: height }}
      onPointerEnter={() => setPointed(true)}
      onPointerLeave={() => setPointed(false)}
    >
      {width > 0 ? <Lane {...lane} geometry={{ width: Math.floor(width), height, road, cut }} /> : null}
      {pointed && holds && holds.length > 0 ? (
        <dl className={classes.readout} aria-hidden>
          {holds.map((load) => (
            <div key={load.key}>
              <dt>{load.name}</dt>
              <dd>{figure(load.waiting)}</dd>
            </div>
          ))}
        </dl>
      ) : null}
    </div>
  );
}

/** The steps of the scale in figures, under or over a lane: one for each cut in its bed, or three where it is short. */
export function LaneAxis({ road }: Readonly<{ road: number }>) {
  const last = LANE_STEPS.length - 1;
  return (
    <span className={classes.axis} style={{ marginInline: road > 0 ? road + 3 : 0 }} aria-hidden>
      {LANE_STEPS.map((step, i) => (
        <span
          key={step}
          data-edge={i === 0 ? 'end' : i === last ? 'start' : undefined}
          style={{ insetInlineEnd: `${(i / last) * 100}%` }}
        >
          {step}
        </span>
      ))}
    </span>
  );
}
