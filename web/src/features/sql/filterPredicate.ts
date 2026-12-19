import type { SearchFieldsRequest } from './api.ts';
import { quoteIdentifier, quoteLiteral } from './queryEdits.ts';

export type Operator = 'eq' | 'ne' | 'gt' | 'lt' | 'contains' | 'empty' | 'set' | 'between';

export interface Values {
  field: string;
  operator: Operator;
  value: string;
  upper: string;
}

/** The field prefixes the grammar knows beyond the catalogue's columns (design 3.1), offered as hints. */
export const FIELD_HINTS = ['props.', 'headers.', "body->>'"];

/** Which sampled names a typed field asks for, and the prefix to complete. */
export function fieldKind(text: string): { kind: SearchFieldsRequest['kind']; prefix: string } | null {
  if (text.startsWith('props.')) return { kind: 'PROPERTY', prefix: text.slice('props.'.length) };
  if (text.startsWith('headers.')) return { kind: 'HEADER', prefix: text.slice('headers.'.length) };
  if (text.startsWith("body->>'")) return { kind: 'JSON_PATH', prefix: text.slice("body->>'".length) };
  return null;
}

export const NEEDS_VALUE: ReadonlySet<Operator> = new Set(['eq', 'ne', 'gt', 'lt', 'contains', 'between']);

const NUMBER = /^-?\d+(\.\d+)?$/;

/** The text of a value: a bare number for a numeric column, a quoted literal otherwise. */
function literal(value: string, type: string | undefined): string {
  if (type === 'number' && NUMBER.test(value)) return value;
  if (type === 'boolean' && /^(true|false)$/i.test(value)) return value.toLowerCase();
  return quoteLiteral(value);
}

/** The predicate the three steps describe. Exported for the tests. */
export function filterPredicate(values: Values, columns: Readonly<Record<string, string>>): string {
  const typed = values.field.trim();
  const known = Object.keys(columns);
  const dotted = FIELD_HINTS.some((h) => typed.startsWith(h));
  const field = dotted ? typed : quoteIdentifier(typed, known);
  const type = columns[typed];
  const v = values.value.trim();
  switch (values.operator) {
    case 'eq':
      return `${field} = ${literal(v, type)}`;
    case 'ne':
      return `${field} <> ${literal(v, type)}`;
    case 'gt':
      return `${field} > ${literal(v, type)}`;
    case 'lt':
      return `${field} < ${literal(v, type)}`;
    case 'contains':
      return `${field} LIKE ${quoteLiteral(`%${v}%`)}`;
    case 'empty':
      return `${field} IS NULL`;
    case 'set':
      return `${field} IS NOT NULL`;
    case 'between':
      return `${field} BETWEEN ${literal(v, type)} AND ${literal(values.upper.trim(), type)}`;
  }
}
