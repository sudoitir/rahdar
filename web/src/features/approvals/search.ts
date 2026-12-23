/** The ready-made policy a new one starts from, when the address names one. */
export function startSearch(raw: Record<string, unknown>): { from?: string } {
  return typeof raw.from === 'string' && raw.from ? { from: raw.from } : {};
}

const versionOf = (value: unknown): number | undefined => {
  const number = Number(value);
  return Number.isInteger(number) && number > 0 ? number : undefined;
};

/** The two versions a policy's page compares. */
export function comparedSearch(raw: Record<string, unknown>): { before?: number; after?: number } {
  const [before, after] = [versionOf(raw.before), versionOf(raw.after)];
  return { ...(before && { before }), ...(after && { after }) };
}
