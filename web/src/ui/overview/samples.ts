/** Fewer known samples than this draw no line: one point is a value, not a trend. */
export const MIN_SPARK_SAMPLES = 2;

/** How many samples of a series are known. */
export const knownSamples = (values: readonly (number | null)[]): number => values.filter((v) => v !== null).length;
