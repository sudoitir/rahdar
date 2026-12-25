import { readdirSync, readFileSync } from 'node:fs';
import { join } from 'node:path';
import {
  isJsxElement,
  isJsxExpression,
  isJsxFragment,
  isJsxText,
  isNoSubstitutionTemplateLiteral,
  isStringLiteral,
  isTemplateExpression,
  type Node,
} from 'typescript/ast';
import { API } from 'typescript/sync';
import { describe, expect, it } from 'vitest';

/**
 * The words guard: what a screen says stays short and in the console's own terms. It reads every string and every element
 * with words under features/, kernel/ and ui/, and fails a text that is longer than the longest dialog may be, that has an
 * em dash or the number of a decision, or that calls a thing by a name it no longer has. The shorter limits, by kind of
 * text, are in .claude/rules/20-frontend.md.
 */

/** One piece of text a user can read: a string, or an element with the words inside it, `…` for what is filled in. */
interface Words {
  readonly path: string;
  readonly line: number;
  readonly text: string;
}

const squeeze = (text: string) => text.replace(/\s+/g, ' ').trim();

/** The words of a node as they are read, or null where it is no text. */
function read(node: Node): string | null {
  if (isJsxText(node)) return node.text;
  if (isStringLiteral(node) || isNoSubstitutionTemplateLiteral(node)) return node.text;
  if (isTemplateExpression(node)) {
    return node.head.text + node.templateSpans.map((span) => `…${span.literal.text}`).join('');
  }
  if (isJsxExpression(node)) return node.expression ? (read(node.expression) ?? '…') : '';
  if (isJsxElement(node) || isJsxFragment(node)) return node.children.map((child) => read(child) ?? '…').join('');
  return null;
}

function parse(api: API, root: string, path: string, code = readFileSync(path, 'utf8')): Words[] {
  using parsed = api.createSourceFile(path, code.replace(/^\uFEFF/, ''));
  const source = parsed.sourceFile;
  const found: Words[] = [];
  const visit = (node: Node, inside = false): void => {
    // An element with words of its own is read whole, with what is inside it.
    const whole =
      (isJsxElement(node) || isJsxFragment(node)) && node.children.some((c) => isJsxText(c) && c.text.trim() !== '');
    const text =
      whole || isStringLiteral(node) || isNoSubstitutionTemplateLiteral(node) || isTemplateExpression(node)
        ? inside
          ? null
          : read(node)
        : null;
    if (text !== null && /\s/.test(squeeze(text))) {
      const line = source.getLineAndCharacterOfPosition(node.getStart(source)).line + 1;
      found.push({ path: path.slice(root.length + 1), line, text: squeeze(text) });
    }
    node.forEachChild((child) => {
      // What was read with the element is not read again; its attributes, and what it chooses between, are.
      const taken = (whole || inside) && (isJsxElement(node) || isJsxFragment(node) || isJsxExpression(node));
      visit(child, taken && read(child) !== null && !(isJsxExpression(child) && unread(child)));
    });
  };
  visit(source);
  return found;
}

const unread = (node: Node) => isJsxExpression(node) && node.expression !== undefined && read(node.expression) === null;

/** Every text under `dirs`, tests and the gallery left out. */
function wordsOf(root: string, dirs: readonly string[]): Words[] {
  const paths = dirs
    .flatMap((dir) =>
      readdirSync(join(root, dir), { recursive: true, encoding: 'utf8' }).map((name) => join(root, dir, name)),
    )
    .filter((path) => /\.tsx?$/.test(path) && !/\.(test|d)\.tsx?$|\/gallery\/|fixtures/.test(path))
    .sort();
  const api = new API();
  try {
    return paths.flatMap((path) => parse(api, root, path));
  } finally {
    api.close();
  }
}

/** The longest a danger dialog may be, and so anything. */
const MOST = 40;
const count = (text: string) => text.split(/\s+/).filter((word) => /\w/.test(word)).length;

/** Names a thing no longer has, each with the one it has. */
const RETIRED: readonly (readonly [RegExp, string])[] = [
  [/\b(?:last|next|first|subscription) (?:scrape|sweep|tick)\b|\breconcile pass\b/i, 'last update, next update'],
  [/\bcapability ledger\b/i, 'Supported features'],
];

/** Texts that may be longer, each with why. */
const LONGER: Readonly<Record<string, string>> = {
  'kernel/shell/Lockup.tsx': 'the outline of the mark, which is drawn and not read',
  'kernel/approvals/ApproverQuorumNotice.tsx': 'says how to get out of approvals nobody can give',
};

function faults({ path, line, text }: Words): string[] {
  const at = `${path}:${line}`;
  return [
    ...(count(text) > MOST && !(path in LONGER) ? [`${at} has ${count(text)} words, at most ${MOST}: ${text}`] : []),
    // Alone it is the mark for "no value".
    ...(/\w.*—|—.*\w/.test(text) ? [`${at} has an em dash: ${text}`] : []),
    ...(/\bADR-\d/.test(text) ? [`${at} names a decision record: ${text}`] : []),
    ...RETIRED.filter(([old]) => old.test(text)).map(([, now]) => `${at} should say ${now}: ${text}`),
  ];
}

describe('the words guard', () => {
  it('reads strings, templates and elements whole, and finds each fault', () => {
    const api = new API();
    const seeded = [
      'export const A = () => (',
      `  <p title="Read at the last scrape">${'word '.repeat(39)}<b>one two</b></p>`,
      ');',
      "export const b = 'Halted — nothing was applied';",
      'export const c = `${1} of them (ADR-0091)`;',
      "export const none = '—';",
    ].join('\n');
    try {
      const found = parse(api, '/src', '/src/seeded.tsx', seeded).flatMap(faults);
      expect(found.map((f) => f.replace(/:(?= ).*/, ''))).toEqual([
        'seeded.tsx:2 has 41 words, at most 40',
        'seeded.tsx:2 should say last update, next update',
        'seeded.tsx:4 has an em dash',
        'seeded.tsx:5 names a decision record',
      ]);
    } finally {
      api.close();
    }
  });

  it('finds none on the screens', () => {
    const words = wordsOf(join(process.cwd(), 'src'), ['features', 'kernel', 'ui']);
    expect(words.length).toBeGreaterThan(5_000);
    expect(words.flatMap(faults)).toEqual([]);
  }, 60_000);
});
