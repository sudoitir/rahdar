/** The words of a link, in one vocabulary for every system and every place that states one. */
const COUNT = new Intl.NumberFormat('en-US');

/**
 * The words of a link, in one vocabulary for every system: who is joined and which way, what state it is in, how many it
 * stands for, and whether it is broken. The tone is a shape beside the words, never a colour alone. Under a group, in a
 * pair and in the panel it reads the same.
 */
export function linkWords({
  from,
  to,
  directed,
  count,
  words,
  broken,
}: Readonly<{
  from?: string;
  to?: string;
  directed: boolean;
  count?: number | null;
  words: string;
  broken: boolean;
}>): string {
  const ends = from && to ? (directed ? from + ' to ' + to : from + ' and ' + to) + ': ' : '';
  const number = count === null || count === undefined ? '' : ' (' + COUNT.format(count) + ')';
  return ends + words + number + (broken ? ', broken' : '');
}
