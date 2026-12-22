import type { Setting, SettingChange } from './api.ts';

/** `n` with the singular or plural noun after it: "1 change", "2 changes". */
export const plural = (n: number, one: string, many: string) => `${n} ${n === 1 ? one : many}`;

const ISO_DURATION = /^P(?:(\d+)D)?(?:T(?:(\d+)H)?(?:(\d+)M)?(?:(\d+(?:\.\d+)?)S)?)?$/;
const UNITS = [
  ['d', 86_400_000],
  ['h', 3_600_000],
  ['m', 60_000],
  ['s', 1_000],
  ['ms', 1],
] as const;

/**
 * A duration as its field asks for it to be written, with one number and one unit: "PT5S" is "5s" and "PT1H30M" is
 * "90m". The server takes both forms and hands back the one a setting was declared or stored in. Any other text is kept.
 */
export function plainDuration(value: string): string {
  const parts = ISO_DURATION.exec(value);
  if (!parts || parts.slice(1).every((part) => part === undefined)) return value;
  const [days, hours, minutes, seconds] = parts.slice(1).map((part) => Number(part ?? 0));
  const ms = Math.round(days * 86_400_000 + hours * 3_600_000 + minutes * 60_000 + seconds * 1_000);
  if (ms === 0) return '0s';
  const [unit, size] = UNITS.find(([, each]) => ms % each === 0) ?? UNITS[4];
  return `${ms / size}${unit}`;
}

/** `setting` with every duration it holds written as its field asks for it: what it is, its default and what waits. */
export function plainSetting(setting: Setting): Setting {
  if (setting.kind !== 'DURATION' && setting.kind !== 'DURATION_OR_OFF') return setting;
  return {
    ...setting,
    value: plainDuration(setting.value),
    defaultValue: plainDuration(setting.defaultValue),
    min: setting.min == null ? setting.min : plainDuration(setting.min),
    max: setting.max == null ? setting.max : plainDuration(setting.max),
    pending: setting.pending.map((p) => (p.value == null ? p : { ...p, value: plainDuration(p.value) })),
  };
}

/** One settings category: the settings of one module, or of one plugin, shown as one tab. */
export interface Category {
  id: string;
  title: string;
  /** Rahdar's own modules are listed under Rahdar, an installed plugin's under Plugins. */
  group: 'rahdar' | 'plugins';
  /** In the order the server sends them, which is the order their module declares them. */
  keys: string[];
}

/**
 * The categories of `settings`, by title. A plugin's settings are namespaced by its id, so a category is a
 * plugin's when the manifest lists an installed plugin with that id (`plugins`, id to title), and is then
 * named after the plugin; any other is Rahdar's.
 */
export function categoriesOf(settings: Record<string, Setting>, plugins: ReadonlyMap<string, string>) {
  const byId = new Map<string, Category>();
  for (const [key, setting] of Object.entries(settings)) {
    const existing = byId.get(setting.category);
    if (existing) {
      existing.keys.push(key);
      continue;
    }
    byId.set(setting.category, {
      id: setting.category,
      title: plugins.get(setting.category) ?? setting.categoryTitle,
      group: plugins.has(setting.category) ? 'plugins' : 'rahdar',
      keys: [key],
    });
  }
  return [...byId.values()].sort((a, b) => a.title.localeCompare(b.title));
}

/** The words of a search, lower-cased; a setting matches when it contains every one. */
export function searchTerms(query: string | undefined): string[] {
  return (query ?? '').toLowerCase().split(/\s+/).filter(Boolean);
}

/** Whether a setting matches every term, in its key, label, hint or category. */
export function matches(key: string, setting: Setting, terms: readonly string[]): boolean {
  if (terms.length === 0) return true;
  const text = `${key} ${setting.label} ${setting.hint} ${setting.categoryTitle}`.toLowerCase();
  return terms.every((term) => text.includes(term));
}

/** A setting as the draft holds it: the value shown in its input, or a reset to its default. */
export interface DraftField {
  key: string;
  kind: string;
  value: string;
  reset: boolean;
}

export const fieldOf = (key: string, setting: Setting): DraftField => ({
  key,
  kind: setting.kind,
  value: setting.value,
  reset: false,
});

/** The change a draft field makes to the stored setting, or null when it makes none. */
export function changeOf(field: DraftField, setting: Setting | undefined): SettingChange | null {
  if (!setting) return null;
  if (field.reset) return setting.overridden ? { key: field.key, reset: true } : null;
  return field.value === setting.value ? null : { key: field.key, value: field.value };
}

/** What a change sets, in words: its value, or the default it resets to. */
export const changedTo = (change: SettingChange, setting: Setting) =>
  change.reset ? `${setting.defaultValue} (default)` : (change.value ?? '');

const WHOLE_NUMBER = /^-?\d+$/;

/**
 * What can be said about a value without asking the server: that it is missing, not a whole number, or a
 * cron expression with the wrong number of fields. Ranges and duration syntax are the server's, through the
 * preview, so the two can never disagree.
 */
export function localError(kind: string, value: string): string | null {
  const v = value.trim();
  if (kind === 'BOOLEAN') return null;
  if (!v) return 'Enter a value. To go back to the default, use Reset to default.';
  if (kind === 'INT' && !WHOLE_NUMBER.test(v)) return 'Enter a whole number.';
  if (kind === 'CRON' && v.split(/\s+/).length !== 6) {
    return 'Enter six fields: second, minute, hour, day of month, month and day of week.';
  }
  return null;
}

/**
 * The server's reason a value is refused, as it reads beside the field: the server names the setting's key
 * ("gate.max-hold must be between 1m and 365d") because an API caller needs it, but beside its own field the key
 * only repeats the label above.
 */
export function besideField(key: string, message: string): string {
  if (!message.startsWith(`${key} `)) return message;
  const rest = message.slice(key.length + 1);
  const sentence = rest.charAt(0).toUpperCase() + rest.slice(1);
  return /[.!?]$/.test(sentence) ? sentence : `${sentence}.`;
}

/** The range a bounded setting accepts, in the setting's own syntax; empty when only the kind limits it. */
export function boundsText({ kind, min, max }: Pick<Setting, 'kind' | 'min' | 'max'>): string {
  if (kind === 'INT') {
    return max == null ? `A whole number, at least ${min ?? 1}.` : `A whole number from ${min ?? 1} to ${max}.`;
  }
  if (kind !== 'DURATION' && kind !== 'DURATION_OR_OFF') return '';
  const forever = max === 'forever';
  const ceiling = max == null || forever ? null : max;
  let range = '';
  if (min != null && ceiling != null) range = `From ${min} to ${ceiling}.`;
  else if (min != null) range = `At least ${min}.`;
  else if (ceiling != null) range = `At most ${ceiling}.`;
  return forever ? `${range} Enter forever for no limit.`.trim() : range;
}
