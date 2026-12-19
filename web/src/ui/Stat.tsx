import { useId, type ReactNode } from 'react';
import { VisuallyHidden } from '@mantine/core';

import classes from './Stat.module.css';
import { useTruncated } from './useTruncated.ts';

/**
 * A labelled figure. A `null` value renders "Unavailable" (or `unavailableLabel`, such as "Withheld" or
 * "Not reported", when the figure is absent for a more specific reason), with `unavailableReason` written out
 * beneath it so the reason is read by every route (keyboard, screen reader, pointer), never "0":
 * an absent number that reads as zero is the most dangerous misreading. A `0` value is a real zero.
 *
 * <p>Figures are tabular, so a change between refreshes is visible without reading digits. While
 * `loading`, the figure's place is reserved at the size it will have, so what arrives does not move
 * the page.
 */
export function Stat({
  label,
  value,
  unit,
  unavailableLabel = 'Unavailable',
  unavailableMark,
  unavailableReason,
  describedBy,
  caveat,
  clampReason = false,
  loading = false,
}: Readonly<{
  /** The figure's name, or a link that carries it. */
  label: ReactNode;
  /** The figure, or `null` when it is not known. */
  value: ReactNode;
  /** Shown after the figure, such as "msg/s". Omitted while the figure is unavailable. */
  unit?: string;
  /** The word shown in place of a figure that is not known. */
  unavailableLabel?: string;
  /**
   * A mark shown instead of `unavailableLabel` (which assistive technology still reads), for a band that says the
   * reason once under its figures: "—".
   */
  unavailableMark?: string;
  /** Why the figure is not known; shown only when `value` is `null`. */
  unavailableReason?: string;
  /** The id of a reason said elsewhere (under a band), named as the figure's description when it has none here. */
  describedBy?: string;
  /** Why a known figure is only an estimate; shown only when `value` is not `null`. */
  caveat?: string;
  /** Keep the reason to two lines with an ellipsis (and a `title` when it is cut); it stays whole for assistive technology. */
  clampReason?: boolean;
  loading?: boolean;
}>) {
  const reasonId = useId();
  const unavailable = value === null || value === undefined;
  let reason: string | undefined;
  if (!loading) reason = unavailable ? unavailableReason : caveat;
  let figure: ReactNode;
  if (loading) {
    figure = (
      <>
        <span className={classes.skeleton} aria-hidden="true" />
        <VisuallyHidden>Loading</VisuallyHidden>
      </>
    );
  } else if (unavailable) {
    figure = unavailableMark ? (
      <span className={classes.unavailable}>
        <span aria-hidden="true">{unavailableMark}</span>
        <VisuallyHidden>{unavailableLabel}</VisuallyHidden>
      </span>
    ) : (
      <span className={classes.unavailable}>{unavailableLabel}</span>
    );
  } else {
    figure = (
      <>
        {value}
        {unit ? <span className={classes.unit}>{unit}</span> : null}
      </>
    );
  }
  return (
    <dl className={classes.root} aria-busy={loading || undefined}>
      <dt className={classes.label}>{label}</dt>
      <dd className={classes.value} aria-describedby={reason ? reasonId : describedBy}>
        {figure}
      </dd>
      {reason ? <Reason id={reasonId} text={reason} clamp={clampReason} /> : null}
    </dl>
  );
}

function Reason({ id, text, clamp }: Readonly<{ id: string; text: string; clamp: boolean }>) {
  const { ref, truncated } = useTruncated<HTMLElement>(text);
  return (
    <dd
      ref={ref}
      id={id}
      className={classes.reason}
      data-clamp={clamp || undefined}
      title={clamp && truncated ? text : undefined}
    >
      {text}
    </dd>
  );
}
