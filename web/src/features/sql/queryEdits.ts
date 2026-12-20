/**
 * How the click paths of Message search change the query text (ADR-0274, design 2.9). Pure: every function takes the
 * text and the clause ranges the server's plan reported, and returns edits to apply. The web never parses SQL, so a
 * range always comes from `PlanView.clauses`, `scope.clause` or `time.clause`; the only reading done here is a
 * scan of one WHERE clause for a top-level `OR`, which decides whether to wrap it before appending.
 */

/** UTF-16 offsets into the query text, half-open (the server's `Range`). */
export interface TextRange {
  from: number;
  to: number;
}

/** One replacement of a range of the text (the server's `Edit`). */
export interface TextEdit {
  from: number;
  to: number;
  insert: string;
}

/** The ranges of the query's clauses, as the plan reports them; null for a clause the query does not have. */
export interface QueryClauses {
  select: TextRange;
  from: TextRange;
  where: TextRange | null;
  groupBy: TextRange | null;
  orderBy: TextRange | null;
  limit: TextRange | null;
}

/** Applies non-overlapping edits, however they are ordered. */
export function applyEdits(text: string, edits: readonly TextEdit[]): string {
  let out = text;
  for (const edit of [...edits].sort((a, b) => b.from - a.from || b.to - a.to)) {
    out = out.slice(0, edit.from) + edit.insert + out.slice(edit.to);
  }
  return out;
}

/** A SQL string literal: single quotes, with each quote inside doubled. */
export function quoteLiteral(value: string): string {
  return `'${value.replaceAll("'", "''")}'`;
}

const BARE_IDENTIFIER = /^[A-Za-z_]\w*$/;

/** A column or field name: bare when it is in the catalogue (`known`), double-quoted otherwise. */
export function quoteIdentifier(name: string, known: ReadonlySet<string> | readonly string[]): string {
  const catalogue = known instanceof Set ? known : new Set(known);
  if (catalogue.has(name) && BARE_IDENTIFIER.test(name)) return name;
  return `"${name.replaceAll('"', '""')}"`;
}

/** The text of a clause range. */
function slice(text: string, range: TextRange): string {
  return text.slice(range.from, range.to);
}

/** The end of a range without the whitespace a clause may carry after its last token. */
function trimmedEnd(text: string, range: TextRange): number {
  let end = range.to;
  while (end > range.from && /\s/.test(text.charAt(end - 1))) end -= 1;
  return end;
}

/** The offset where the condition starts, after a leading `WHERE` keyword when the range includes it. */
function conditionStart(text: string, where: TextRange): number {
  const keyword = /^\s*where\b\s*/i.exec(slice(text, where));
  return where.from + (keyword ? keyword[0].length : 0);
}

/**
 * Whether the condition has an `OR` outside parentheses, quotes and comments; appending `AND x` to it would bind
 * to the last branch only. `BETWEEN a AND b` needs no special case, since only `OR` is looked for.
 */
export function hasTopLevelOr(condition: string): boolean {
  let depth = 0;
  let i = 0;
  while (i < condition.length) {
    const c = condition.charAt(i);
    if (c === "'" || c === '"') {
      i = endOfQuoted(condition, i, c);
    } else if (c === '-' && condition.startsWith('--', i)) {
      const eol = condition.indexOf('\n', i);
      i = eol < 0 ? condition.length : eol + 1;
    } else if (c === '/' && condition.startsWith('/*', i)) {
      const end = condition.indexOf('*/', i + 2);
      i = end < 0 ? condition.length : end + 2;
    } else if (c === '(') {
      depth += 1;
      i += 1;
    } else if (c === ')') {
      depth = Math.max(0, depth - 1);
      i += 1;
    } else if (depth === 0 && /[Oo]/.test(c) && isOrAt(condition, i)) {
      return true;
    } else {
      i += 1;
    }
  }
  return false;
}

/** The offset after the quoted run that starts at `start`, where a doubled quote is part of the run. */
function endOfQuoted(text: string, start: number, quote: string): number {
  let i = start + 1;
  while (i < text.length) {
    if (text.charAt(i) === quote) {
      if (text.charAt(i + 1) !== quote) return i + 1;
      i += 2;
    } else {
      i += 1;
    }
  }
  return text.length;
}

function isOrAt(text: string, i: number): boolean {
  if (text.slice(i, i + 2).toLowerCase() !== 'or') return false;
  const before = i === 0 ? '' : text.charAt(i - 1);
  const after = text.charAt(i + 2);
  return !/\w/.test(before) && !/\w/.test(after);
}

/**
 * The edits that append `predicate` to the query as one more AND term: after the WHERE's last token (before
 * `GROUP BY`, `ORDER BY` and `LIMIT`), wrapping an existing top-level OR in parentheses first; without a WHERE,
 * ` WHERE <predicate>` after FROM.
 */
export function appendPredicate(text: string, clauses: QueryClauses, predicate: string): TextEdit[] {
  const { where } = clauses;
  if (!where) {
    const at = trimmedEnd(text, clauses.from);
    return [{ from: at, to: at, insert: ` WHERE ${predicate}` }];
  }
  const end = trimmedEnd(text, where);
  const start = conditionStart(text, where);
  if (hasTopLevelOr(text.slice(start, end))) {
    return [
      { from: start, to: start, insert: '(' },
      { from: end, to: end, insert: `) AND ${predicate}` },
    ];
  }
  return [{ from: end, to: end, insert: ` AND ${predicate}` }];
}

/**
 * The edits that group the result by `field`: the projection becomes `field, COUNT(*)` and `GROUP BY field` follows the
 * WHERE (or FROM). A query that already groups gets the field added to both lists.
 */
export function groupByEdits(text: string, clauses: QueryClauses, field: string): TextEdit[] {
  // The select range runs from the SELECT keyword to the start of FROM, so the projection is what follows the keyword.
  const keyword = /^\s*select\b/i.exec(text.slice(clauses.select.from, clauses.select.to));
  const projection = { from: clauses.select.from + (keyword ? keyword[0].length : 0), to: clauses.select.to };
  if (clauses.groupBy) {
    const end = trimmedEnd(text, clauses.groupBy);
    return [
      { from: projection.from, to: projection.from, insert: ` ${field},` },
      { from: end, to: end, insert: `, ${field}` },
    ];
  }
  const end = trimmedEnd(text, clauses.where ?? clauses.from);
  return [
    { from: projection.from, to: projection.to, insert: ` ${field}, COUNT(*) ` },
    { from: end, to: end, insert: ` GROUP BY ${field}` },
  ];
}

/**
 * Replaces the scope or time clause the plan located (`scope.clause`, `time.clause`) with `predicate`; when the
 * query has none, appends it.
 */
export function replaceClause(
  text: string,
  clauses: QueryClauses,
  clause: TextRange | null,
  predicate: string,
): TextEdit[] {
  if (!clause) return appendPredicate(text, clauses, predicate);
  return [{ from: clause.from, to: trimmedEnd(text, clause), insert: predicate }];
}

/**
 * Removes the scope or time clause the plan located, with the `AND` that joined it to its neighbour; when it was the
 * whole condition, the `WHERE` goes too. A clause the plan did not find leaves the text as it is.
 */
export function removeClause(text: string, clauses: QueryClauses, clause: TextRange | null): TextEdit[] {
  if (!clause) return [];
  const end = trimmedEnd(text, clause);
  const { where } = clauses;
  if (where) {
    const start = conditionStart(text, where);
    const whereEnd = trimmedEnd(text, where);
    if (clause.from <= start && end >= whereEnd) {
      let from = where.from;
      if (start === where.from) {
        const keyword = /\bwhere\s*$/i.exec(text.slice(0, where.from));
        if (keyword) from = keyword.index;
      }
      while (from > 0 && /\s/.test(text.charAt(from - 1))) from -= 1;
      return [{ from, to: whereEnd, insert: '' }];
    }
  }
  const after = /^\s+AND\s+/i.exec(text.slice(end));
  if (after) return [{ from: clause.from, to: end + after[0].length, insert: '' }];
  const before = andBefore(text, clause.from);
  if (before >= 0) return [{ from: before, to: end, insert: '' }];
  return [{ from: clause.from, to: end, insert: '' }];
}

/** Where the `AND` that ends the text before `end` starts, with the space on both sides of it, or -1. A scan from the end. */
function andBefore(text: string, end: number): number {
  const skipBack = (at: number) => {
    let i = at;
    while (i > 0 && /\s/.test(text.charAt(i - 1))) i -= 1;
    return i;
  };
  const word = skipBack(end);
  if (word === end || text.slice(word - 3, word).toLowerCase() !== 'and') return -1;
  const start = skipBack(word - 3);
  return start === word - 3 ? -1 : start;
}

/** `cluster = 'a'`, or `cluster IN ('a', 'b')` for several; the picker writes names, never ids. */
export function scopePredicate(clusterNames: readonly string[]): string {
  const [only] = clusterNames;
  if (clusterNames.length === 1 && only !== undefined) return `cluster = ${quoteLiteral(only)}`;
  return `cluster IN (${clusterNames.map(quoteLiteral).join(', ')})`;
}

/** `timestamp >= now() - INTERVAL '1 hour'`; `interval` is the SQL interval text, such as `1 hour`. */
export function relativeTimePredicate(interval: string): string {
  return `timestamp >= now() - INTERVAL ${quoteLiteral(interval)}`;
}

/** `timestamp BETWEEN '…Z' AND '…Z'`, always in UTC whatever zone the pickers show. */
export function betweenTimePredicate(from: Date, to: Date): string {
  return `timestamp BETWEEN ${quoteLiteral(utc(from))} AND ${quoteLiteral(utc(to))}`;
}

/** An instant as UTC to the second, `2026-12-19T10:00:00Z`. */
function utc(date: Date): string {
  return date.toISOString().replace(/\.\d{3}Z$/, 'Z');
}

/** The column (1-based) of an offset in the text, counted from the last line break. */
export function columnOf(query: string, offset: number): number {
  return offset - (query.lastIndexOf('\n', offset - 1) + 1) + 1;
}
