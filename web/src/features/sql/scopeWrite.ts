import type { SearchPlan } from './api.ts';
import {
  appendPredicate,
  applyEdits,
  groupByEdits,
  removeClause,
  replaceClause,
  type QueryClauses,
  type TextRange,
} from './queryEdits.ts';

/** The query a click starts from when the editor is empty. */
export const EMPTY_QUERY = 'SELECT * FROM "*"';

/** The clauses of the starting query, which the plan has not been asked about. */
const EMPTY_CLAUSES: QueryClauses = {
  select: { from: 0, to: 6 },
  from: { from: 7, to: EMPTY_QUERY.length },
  where: null,
  groupBy: null,
  orderBy: null,
  limit: null,
};

/** The text to edit and the ranges of its clauses; null when the plan cannot say (the query does not parse). */
function target(query: string, plan: SearchPlan): { text: string; clauses: QueryClauses } | null {
  if (!query.trim()) return { text: EMPTY_QUERY, clauses: EMPTY_CLAUSES };
  return plan.clauses ? { text: query, clauses: plan.clauses } : null;
}

/**
 * The text after a click on the scope bar: the clause the plan located is replaced, or removed when `predicate` is
 * null; a query with no such clause gets the predicate appended. Null when the plan cannot locate the clauses.
 */
export function writeClause(
  query: string,
  plan: SearchPlan,
  clause: TextRange | null,
  predicate: string | null,
): string | null {
  const t = target(query, plan);
  if (!t) return null;
  const edits =
    predicate === null ? removeClause(t.text, t.clauses, clause) : replaceClause(t.text, t.clauses, clause, predicate);
  return applyEdits(t.text, edits);
}

/** The text with `predicate` added as one more AND term (design 2.9); null when the plan cannot locate the clauses. */
export function writeAppend(query: string, plan: SearchPlan, predicate: string): string | null {
  const t = target(query, plan);
  return t ? applyEdits(t.text, appendPredicate(t.text, t.clauses, predicate)) : null;
}

/** The text grouped by `field` with a count (design 2.6); null when the plan cannot locate the clauses. */
export function writeGroupBy(query: string, plan: SearchPlan, field: string): string | null {
  const t = target(query, plan);
  return t ? applyEdits(t.text, groupByEdits(t.text, t.clauses, field)) : null;
}
