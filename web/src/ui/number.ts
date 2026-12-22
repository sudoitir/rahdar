/**
 * The one way the console writes a number: grouped in threes with a comma, in every browser. A number of the browser's own
 * locale stood beside grouped ones on the same page, so 388988, 388,988 and 388.988 were three ways to write one count.
 */
const WHOLE = new Intl.NumberFormat('en-US');
const TENTHS = new Intl.NumberFormat('en-US', { maximumFractionDigits: 1 });
const COMPACT = new Intl.NumberFormat('en-US', { notation: 'compact', maximumFractionDigits: 1 });
const PERCENT = new Intl.NumberFormat('en-US', { style: 'percent', maximumFractionDigits: 1 });

/** A count in full: 388,988. */
export const formatNumber = (value: number): string => WHOLE.format(value);

/** A measured value with one decimal at most: 1,202.5. */
export const formatTenths = (value: number): string => TENTHS.format(value);

/** A figure where its digits have no room, such as an axis or an edge: 1.1M, and 12k as on the lanes. */
export const formatCompact = (value: number): string => COMPACT.format(value).replace('K', 'k');

/** A share of a whole, given as 0 to 1: 12.5%. */
export const formatPercent = (value: number): string => PERCENT.format(value);
