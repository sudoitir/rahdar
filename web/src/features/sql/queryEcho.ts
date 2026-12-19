/**
 * What the folded line shows of a query (design 2.4): from `WHERE` when it has one, so the part that decides
 * what is found is what is read, else from `SELECT`. One line: line breaks and runs of space become one space.
 */
export function echoOf(query: string): string {
  const flat = query.replace(/\s+/g, ' ').trim();
  const where = /\bwhere\b/i.exec(flat);
  return where ? flat.slice(where.index) : flat;
}
