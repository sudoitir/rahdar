import { useLocalStorage } from '@mantine/hooks';

/** Where the properties added as columns are kept: per browser, as a list of names. */
export const ADDED_COLUMNS_KEY = 'as:search-columns';

function parse(raw: string | undefined): string[] {
  try {
    const value: unknown = JSON.parse(raw ?? '[]');
    return Array.isArray(value) ? value.filter((v): v is string => typeof v === 'string') : [];
  } catch {
    return [];
  }
}

/**
 * The message properties the operator added as columns with "Add as column", in the order added. A name already
 * there is not added twice. Widths and hidden columns are the table's own state.
 */
export function useAddedColumns(): readonly [string[], (name: string) => void] {
  const [names, setNames] = useLocalStorage<string[]>({
    key: ADDED_COLUMNS_KEY,
    defaultValue: [],
    getInitialValueInEffect: false,
    deserialize: parse,
  });
  const add = (name: string) => setNames((prev) => (prev.includes(name) ? prev : [...prev, name]));
  return [names, add];
}
