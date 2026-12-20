import { describe, expect, it } from 'vitest';

import {
  appendPredicate,
  applyEdits,
  betweenTimePredicate,
  groupByEdits,
  hasTopLevelOr,
  quoteIdentifier,
  quoteLiteral,
  relativeTimePredicate,
  removeClause,
  replaceClause,
  scopePredicate,
  type QueryClauses,
  type TextRange,
} from './queryEdits.ts';

/** The ranges a plan would report for `text`, found by the clause keywords (a test double of the server). */
function clausesOf(text: string): QueryClauses {
  const at = (re: RegExp): number => {
    const m = re.exec(text);
    return m ? m.index : -1;
  };
  const starts = {
    from: at(/\bFROM\b/),
    where: at(/\bWHERE\b/),
    groupBy: at(/\bGROUP BY\b/),
    orderBy: at(/\bORDER BY\b/),
    limit: at(/\bLIMIT\b/),
  };
  const next = (from: number): number => {
    const later = Object.values(starts).filter((s) => s > from);
    return later.length ? Math.min(...later) : text.length;
  };
  const range = (from: number): TextRange | null => (from < 0 ? null : { from, to: next(from) });
  return {
    select: { from: 0, to: starts.from },
    from: range(starts.from) as TextRange,
    where: range(starts.where),
    groupBy: range(starts.groupBy),
    orderBy: range(starts.orderBy),
    limit: range(starts.limit),
  };
}

function append(text: string, predicate: string): string {
  return applyEdits(text, appendPredicate(text, clausesOf(text), predicate));
}

describe('appendPredicate', () => {
  it('adds an AND term at the end of the WHERE, before GROUP BY, ORDER BY and LIMIT', () => {
    expect(append('SELECT * FROM orders WHERE a = 1 GROUP BY cluster ORDER BY x LIMIT 5', 'b = 2')).toBe(
      'SELECT * FROM orders WHERE a = 1 AND b = 2 GROUP BY cluster ORDER BY x LIMIT 5',
    );
    expect(append('SELECT * FROM orders WHERE a = 1 LIMIT 5', 'b = 2')).toBe(
      'SELECT * FROM orders WHERE a = 1 AND b = 2 LIMIT 5',
    );
  });

  it('wraps a top-level OR in parentheses first, so the new term binds to all of it', () => {
    expect(append('SELECT * FROM orders WHERE a = 1 OR b = 2 LIMIT 5', 'c = 3')).toBe(
      'SELECT * FROM orders WHERE (a = 1 OR b = 2) AND c = 3 LIMIT 5',
    );
  });

  it('leaves an OR inside parentheses, quotes and comments alone', () => {
    expect(hasTopLevelOr("(a = 1 OR b = 2) AND c = 'x or y' -- or\n AND d")).toBe(false);
    expect(hasTopLevelOr('a = 1 or b = 2')).toBe(true);
    expect(hasTopLevelOr('color = 1 AND order_id = 2')).toBe(false);
    expect(hasTopLevelOr('a BETWEEN 1 AND 2')).toBe(false);
  });

  it('inserts a WHERE after FROM when there is none, before the clauses that follow', () => {
    expect(append('SELECT * FROM orders LIMIT 5', 'a = 1')).toBe('SELECT * FROM orders WHERE a = 1 LIMIT 5');
    expect(append('SELECT * FROM orders', 'a = 1')).toBe('SELECT * FROM orders WHERE a = 1');
    expect(append('SELECT cluster, COUNT(*) FROM * GROUP BY cluster', 'a = 1')).toBe(
      'SELECT cluster, COUNT(*) FROM * WHERE a = 1 GROUP BY cluster',
    );
  });

  it('works on text with tabs and several lines, where the ranges are offsets', () => {
    expect(append('SELECT *\n\tFROM orders\n\tWHERE a = 1\n\tLIMIT 5', 'b = 2')).toBe(
      'SELECT *\n\tFROM orders\n\tWHERE a = 1 AND b = 2\n\tLIMIT 5',
    );
  });
});

describe('replaceClause', () => {
  it('replaces the scope clause the plan located', () => {
    const text = "SELECT * FROM * WHERE cluster = 'a' AND status = 'x'";
    const clause = { from: text.indexOf('cluster'), to: text.indexOf(' AND') };
    expect(applyEdits(text, replaceClause(text, clausesOf(text), clause, scopePredicate(['a', 'b'])))).toBe(
      "SELECT * FROM * WHERE cluster IN ('a', 'b') AND status = 'x'",
    );
  });

  it('replaces the time clause, and appends when the query has none', () => {
    const text = "SELECT * FROM orders WHERE timestamp >= now() - INTERVAL '1 hour' AND x = 1";
    const clause = { from: text.indexOf('timestamp'), to: text.indexOf(' AND') };
    const day = relativeTimePredicate('24 hours');
    expect(applyEdits(text, replaceClause(text, clausesOf(text), clause, day))).toBe(
      "SELECT * FROM orders WHERE timestamp >= now() - INTERVAL '24 hours' AND x = 1",
    );
    const bare = 'SELECT * FROM orders';
    expect(applyEdits(bare, replaceClause(bare, clausesOf(bare), null, day))).toBe(
      "SELECT * FROM orders WHERE timestamp >= now() - INTERVAL '24 hours'",
    );
  });
});

describe('quoting and predicates', () => {
  it('doubles a quote inside a literal', () => {
    expect(quoteLiteral("o'brien")).toBe("'o''brien'");
    expect(scopePredicate(["o'brien"])).toBe("cluster = 'o''brien'");
  });

  it('double-quotes an identifier outside the catalogue and leaves a catalogue column bare', () => {
    const known = new Set(['status', 'priority']);
    expect(quoteIdentifier('status', known)).toBe('status');
    expect(quoteIdentifier('order id', known)).toBe('"order id"');
    expect(quoteIdentifier('say "hi"', known)).toBe('"say ""hi"""');
    expect(quoteIdentifier('select', ['status'])).toBe('"select"');
  });

  it('writes a Between time clause in UTC whatever the zone', () => {
    expect(betweenTimePredicate(new Date('2026-12-19T10:00:00.000Z'), new Date('2026-12-19T11:30:00.000Z'))).toBe(
      "timestamp BETWEEN '2026-12-19T10:00:00Z' AND '2026-12-19T11:30:00Z'",
    );
  });

  describe('removeClause', () => {
    const rangeOf = (text: string, part: string): TextRange => ({
      from: text.indexOf(part),
      to: text.indexOf(part) + part.length,
    });

    it('drops the WHERE with its only condition', () => {
      const text = "SELECT * FROM t WHERE cluster = 'a' LIMIT 5";
      const out = applyEdits(text, removeClause(text, clausesOf(text), rangeOf(text, "cluster = 'a'")));
      expect(out).toBe('SELECT * FROM t LIMIT 5');
    });

    it('takes the following AND with the first conjunct', () => {
      const text = "SELECT * FROM t WHERE cluster = 'a' AND status = 'X'";
      const out = applyEdits(text, removeClause(text, clausesOf(text), rangeOf(text, "cluster = 'a'")));
      expect(out).toBe("SELECT * FROM t WHERE status = 'X'");
    });

    it('takes the preceding AND with the last conjunct', () => {
      const text = "SELECT * FROM t WHERE status = 'X' AND timestamp >= now() - INTERVAL '1 hour'";
      const out = applyEdits(
        text,
        removeClause(text, clausesOf(text), rangeOf(text, "timestamp >= now() - INTERVAL '1 hour'")),
      );
      expect(out).toBe("SELECT * FROM t WHERE status = 'X'");
    });

    it('does nothing for a clause the plan did not find', () => {
      const text = 'SELECT * FROM t';
      expect(removeClause(text, clausesOf(text), null)).toEqual([]);
    });
  });
});

describe('groupByEdits', () => {
  const group = (text: string, field: string): string => applyEdits(text, groupByEdits(text, clausesOf(text), field));

  it('projects the field with a count and groups by it, after the WHERE and before ORDER BY', () => {
    expect(group("SELECT * FROM t WHERE status = 'X' ORDER BY timestamp", 'props.tenant')).toBe(
      "SELECT props.tenant, COUNT(*) FROM t WHERE status = 'X' GROUP BY props.tenant ORDER BY timestamp",
    );
  });

  it('groups after FROM when there is no WHERE', () => {
    expect(group('SELECT * FROM t LIMIT 5', 'status')).toBe('SELECT status, COUNT(*) FROM t GROUP BY status LIMIT 5');
  });

  it('adds the field to a query that already groups', () => {
    expect(group('SELECT cluster, COUNT(*) FROM t GROUP BY cluster', 'status')).toBe(
      'SELECT status, cluster, COUNT(*) FROM t GROUP BY cluster, status',
    );
  });
});

describe('removeClause on a long run of whitespace', () => {
  it('finds the AND before the clause, and finishes fast when there is none', () => {
    const started = performance.now();
    const gap = ' '.repeat(200_000);
    const withAnd = `SELECT * FROM t WHERE a = 1 AND${gap}b = 2`;
    const at = withAnd.indexOf('b = 2');
    const [edit] = removeClause(withAnd, clausesOf(withAnd), { from: at, to: at + 5 });
    expect(edit?.from).toBe(withAnd.indexOf(' AND'));
    const withoutAnd = `SELECT * FROM t WHERE a = 1 OR${gap}b = 2`;
    const other = withoutAnd.indexOf('b = 2');
    removeClause(withoutAnd, clausesOf(withoutAnd), { from: other, to: other + 5 });
    expect(performance.now() - started).toBeLessThan(1000);
  });
});
