# ADR-0288: Each hour of a series is kept for thirteen months

- **Status**: accepted (extends [ADR-0287](0287-samples-are-packed-by-the-hour-and-clusters-have-totals.md); amends [ADR-0033](0033-metric-read-model.md) and [ADR-0245](0245-the-estate-charts-read-history-in-one-cached-per-caller-read.md))
- **Date**: 2026-12-22

## Context

Samples are kept for seven days. A question such as "is this December busier than the last one" needs a year, and a year of
samples is out of proportion to it.

## Decision

- `metric_day` holds one day of a series in one row: 24 values, and 24 peaks for a gauge. An hour of a gauge is its average, of
  a counter what it counted, and of a cluster's total the value at the end of the hour.
- A day is folded once its last hour is packed, in one transaction with `metric_packing.folded_until`. Days an earlier release
  stored are folded too, oldest first, so an upgrade begins with the history it has. A minute without a stored total is added
  up from the queues before the day is folded.
- The store `metric-history` keeps 400 days unless set otherwise, by the month. A day of samples is not dropped before it is
  folded, and waits three days at most, so that folding that fails cannot fill the disk.
- `SeriesHistory` answers a chart. While the samples reach back far enough it reads them: as long as
  their retention, or less while a longer one has yet to fill or a quota has taken the oldest. Otherwise it reads folded days
  from `metric_day` and the rest from the samples, in steps of 1, 2, 3, 4, 6, 8, 12 or 24 hours. Each divides a day, so the
  two parts meet where a bucket ends.
- Charts offer 30 days, 90 days and 13 months. A window reads at most 500 days.

## Consequences

- About 550 bytes per series and day: about 12 GB a year for 10,000 queues.
- A chart that begins before the samples has no value finer than an hour.
- A split by node over 13 months exceeds the 2,000 points it is otherwise held to: 6,336 for 16 nodes. A wider bucket than a day
  would not end where a folded day does.
- A series is kept as long as its hourly values, so queues that come and go leave their names for 13 months.

## Alternatives considered

- **Raising the retention of the samples** costs about 1.2 GB a day at 10,000 queues.
- **One row per hour** costs four times the space for the same values.
