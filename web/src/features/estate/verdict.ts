/** How a consumer-health verdict is said, as the Consumer health view says it. */
const VERDICTS: Record<string, { label: string; tone: 'neutral' | 'warning' | 'danger' }> = {
  NO_CONSUMERS: { label: 'No consumers', tone: 'danger' },
  STALLED: { label: 'Stalled', tone: 'danger' },
  BROKER_SLOW: { label: 'Slow consumer', tone: 'danger' },
  STARVED: { label: 'Starved', tone: 'warning' },
  FALLING_BEHIND: { label: 'Falling behind', tone: 'warning' },
  DRAINING: { label: 'Draining', tone: 'neutral' },
  PAUSED: { label: 'Paused', tone: 'neutral' },
  HEALTHY: { label: 'Healthy', tone: 'neutral' },
  INSUFFICIENT_DATA: { label: 'Not measured', tone: 'neutral' },
};

/** A verdict in words with its tone; one this build does not know is said to be unrecognised, never shown raw. */
export function verdictWords(verdict: string): { label: string; tone: 'neutral' | 'warning' | 'danger' } {
  return VERDICTS[verdict] ?? { label: 'Unrecognised', tone: 'neutral' };
}
