/** A size in bytes, in the largest unit that keeps it short. */
export function bytes(value: number): string {
  if (value < 1024) return `${value} B`;
  const units = ['KB', 'MB', 'GB', 'TB'];
  let scaled = value / 1024;
  let unit = 0;
  while (scaled >= 1024 && unit < units.length - 1) {
    scaled /= 1024;
    unit += 1;
  }
  return `${scaled.toFixed(scaled < 10 ? 1 : 0)} ${units[unit]}`;
}

export function when(iso?: string | null): string {
  if (!iso) return '—';
  const at = new Date(iso);
  if (Number.isNaN(at.getTime())) return '—';
  // The product's date format, "19 Dec 23:15:04", with the year only when it is not this one.
  const sameYear = at.getFullYear() === new Date().getFullYear();
  return (
    new Intl.DateTimeFormat('en-GB', {
      day: 'numeric',
      month: 'short',
      ...(sameYear ? {} : { year: 'numeric' }),
      hour: '2-digit',
      minute: '2-digit',
      second: '2-digit',
      hourCycle: 'h23',
    })
      .format(at)
      .replace(',', '')
      // The date stays whole at a line's end: "20 Dec 06:06:47" never breaks after the day.
      .replaceAll(' ', '\u00a0')
  );
}
