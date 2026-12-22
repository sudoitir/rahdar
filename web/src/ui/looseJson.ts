export interface JsonPart {
  text: string;
  kind: 'key' | 'value' | 'mark';
}

export interface JsonLine {
  indent: number;
  parts: JsonPart[];
}

export interface JsonField {
  /** Its name, or its whole path where the name alone does not say whose it is: "status", "customer.id". */
  name: string;
  path: string;
  value: string;
}

const TOKEN = /"(?:[^"\\]|\\.)*"?|[{}[\],:]|[^\s{}[\],:"]+/g;
const OPENS = new Set(['{', '[']);
const CLOSES = new Set(['}', ']']);

/** An object or an array has to start as one: "[redacted email]" stands for a body and is not a list. */
const isJson = (text: string) => /^\s*(?:\{\s*(?:["}]|$)|\[\s*(?:["{[\]\d-]|(?:true|false|null)\b|$))/.test(text);

/**
 * JSON laid out line by line, also when it stops in the middle: a list holds only the start of a long body, which no
 * parser accepts. Null when the text is not an object or an array.
 */
export function looseJson(text: string, cut = false): JsonLine[] | null {
  if (!isJson(text)) return null;
  const tokens = text.match(TOKEN) ?? [];
  const lines: JsonLine[] = [{ indent: 0, parts: [] }];
  let depth = 0;
  const add = (part: JsonPart) => lines[lines.length - 1].parts.push(part);
  const next = () => lines.push({ indent: depth, parts: [] });
  tokens.forEach((token, i) => {
    if (OPENS.has(token)) {
      add({ text: token, kind: 'mark' });
      depth += 1;
      if (!CLOSES.has(tokens[i + 1])) next();
    } else if (CLOSES.has(token)) {
      depth = Math.max(0, depth - 1);
      if (!OPENS.has(tokens[i - 1])) next();
      add({ text: token, kind: 'mark' });
    } else if (token === ',') {
      add({ text: ',', kind: 'mark' });
      next();
    } else if (token === ':') {
      add({ text: ': ', kind: 'mark' });
    } else {
      add({ text: token, kind: tokens[i + 1] === ':' ? 'key' : 'value' });
    }
  });
  const shown = lines.filter((line) => line.parts.length > 0);
  if (cut) shown[shown.length - 1]?.parts.push({ text: '…', kind: 'mark' });
  return shown;
}

/** Names that say nothing without what they belong to. */
const BARE = new Set(['id', 'name', 'type', 'value', 'key', 'code', 'at']);

const unquoted = (token: string) => token.replace(/^"|"$/g, '');

/**
 * Every value of a JSON text with its name, in order, without the punctuation: what a one-line preview says. A name that
 * stands more than once, or says nothing alone, is given by its path. A value the text was cut in ends in an ellipsis,
 * so it is never read as a shorter one.
 */
export function looseFields(text: string, cut = false): JsonField[] {
  if (!isJson(text)) return [];
  const tokens = text.match(TOKEN) ?? [];
  const stack: { list: boolean; at: string | number }[] = [];
  const found: { path: string; leaf: string; value: string }[] = [];
  tokens.forEach((token, i) => {
    const top = stack[stack.length - 1];
    if (OPENS.has(token)) stack.push(token === '[' ? { list: true, at: 0 } : { list: false, at: '' });
    else if (CLOSES.has(token)) stack.pop();
    else if (token === ',' && top?.list) top.at = Number(top.at) + 1;
    else if (token === ',' || token === ':' || !top) return;
    else if (tokens[i + 1] === ':') top.at = unquoted(token);
    else {
      const last = cut && i === tokens.length - 1;
      // A name the text was cut in has no value yet.
      if (last && !top.list && tokens[i - 1] !== ':') return;
      const leaf = top.list ? '' : String(top.at);
      found.push({ path: stack.map((s) => s.at).join('.'), leaf, value: unquoted(token) + (last ? '…' : '') });
    }
  });
  const times = new Map<string, number>();
  for (const { leaf } of found) times.set(leaf, (times.get(leaf) ?? 0) + 1);
  return found.map(({ path, leaf, value }) => ({
    name: leaf === '' || BARE.has(leaf) || (times.get(leaf) ?? 0) > 1 ? path : leaf,
    path,
    value,
  }));
}
