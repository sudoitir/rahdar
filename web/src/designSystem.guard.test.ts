import { readdirSync, readFileSync, writeFileSync } from 'node:fs';
import { join, relative } from 'node:path';
import {
  isJsxAttribute,
  isJsxExpression,
  isJsxOpeningElement,
  isJsxSelfClosingElement,
  isNumericLiteral,
  isObjectLiteralExpression,
  isPrefixUnaryExpression,
  isPropertyAssignment,
  isStringLiteral,
  isStringLiteralLikeNode,
  SyntaxKind,
  type JsxAttribute,
  type Node,
} from 'typescript/ast';
import { API } from 'typescript/sync';
import { afterAll, describe, expect, it } from 'vitest';

import { EXEMPTIONS, GUARD_RULES, type GuardRule } from './designSystem.exemptions.ts';

/**
 * The design-system guard (ADR-0249): the theme files are the source of every value, and this test fails a
 * component that carries its own. CSS modules may not hold a colour literal, a px length, a literal font
 * size, weight or line height, or a Mantine colour variable; TSX under features/, kernel/ and ui/ may not
 * hold a numeric size or spacing prop, a Mantine colour name, a Skeleton or Loader outside ui/, or a coloured
 * role="alert". Zero is allowed. A file that cannot use a token is in designSystem.exemptions.ts with its reason,
 * and an exemption that no longer breaks its rule fails here.
 *
 * Patterns are bounded: no nested quantifiers, and each runs over one declaration or one syntax node.
 */

/**
 * While the screens are moved onto the tokens the guard only reports: it writes .guard-report.json and logs
 * the counts. The change that finishes that move sets this to true, and every violation then fails.
 */
const GUARD_ENFORCE = true;

interface Violation {
  readonly path: string;
  readonly rule: GuardRule;
  readonly line: number;
  readonly text: string;
}

const ROOT = process.cwd();
const SRC = join(ROOT, 'src');
const TSX_DIRS = ['features', 'kernel', 'ui'];

function files(dir: string, accept: (name: string) => boolean): string[] {
  return readdirSync(dir, { recursive: true, encoding: 'utf8' })
    .filter(accept)
    .map((name) => join(dir, name))
    .sort();
}

const rel = (path: string): string => relative(ROOT, path).split('\\').join('/');

// ── CSS modules ────────────────────────────────────────────────────────────

const DECLARATION = /([a-z-]{1,60})\s{0,8}:\s{0,8}([^;{}]{1,400})(?=[;}])/g;
const COLOUR_LITERAL = /#[0-9a-fA-F]{3,8}\b|\b(?:rgb|rgba|hsl|hsla|oklch|oklab|hwb)\(/;
const PX_LENGTH = /(?:^|[^\w.-])-?(?:\d{0,6}\.)?\d{1,6}px\b/;
const MANTINE_COLOUR = /var\(\s{0,4}--mantine-color-/;

function lineOf(text: string, index: number): number {
  let line = 1;
  for (let i = 0; i < index; i += 1) if (text.charCodeAt(i) === 10) line += 1;
  return line;
}

function nonZero(length: string): boolean {
  return /[1-9]/.test(length.replace(/\d*\.?\d*(?:px|rem|em)\b/g, (m) => (/[1-9]/.test(m) ? '1' : '0')));
}

function cssViolations(path: string): Violation[] {
  const source = readFileSync(path, 'utf8');
  const text = source.replace(/\/\*[\s\S]*?\*\//g, (comment) => comment.replace(/[^\n]/g, ' '));
  const found: Violation[] = [];
  const add = (rule: GuardRule, index: number, snippet: string): void => {
    found.push({ path: rel(path), rule, line: lineOf(text, index), text: snippet.trim().slice(0, 120) });
  };
  for (const match of text.matchAll(DECLARATION)) {
    const [whole, prop, value] = match;
    const at = match.index;
    if (COLOUR_LITERAL.test(value)) add('css-colour-literal', at, whole);
    if (PX_LENGTH.test(value) && nonZero(value.replace(/var\([^)]*\)/g, ''))) add('css-px-length', at, whole);
    if (MANTINE_COLOUR.test(value)) add('css-mantine-colour-var', at, whole);
    if (!value.includes('var(')) {
      if (prop === 'font-size' && /\d/.test(value)) add('css-font-size-literal', at, whole);
      if (prop === 'font-weight' && /\d|bold|normal|lighter|bolder/.test(value))
        add('css-font-weight-literal', at, whole);
      if (prop === 'line-height' && /\d/.test(value)) add('css-line-height-literal', at, whole);
    }
  }
  return found;
}

// ── TSX ────────────────────────────────────────────────────────────────────

const SIZE_PROPS = /^(?:fw|fz|lh|size|gap|w|h|maw|mah|miw|mih|[pm][xytblrse]?)$/;
/** A string length that is not zero, such as "12px" or "0.75rem". */
const STRING_LENGTH = /^-?(?:\d*\.\d+|[1-9]\d*)(?:px|rem|em)$/;
const COLOUR_NAMES =
  /^(?:dark|gray|grey|red|pink|grape|violet|indigo|blue|cyan|teal|green|lime|yellow|orange|ink|petrol|iris|amber|signal|lagoon|orchid|graphite|cobalt)(?:\.\d)?$/;

function attributeText(attribute: JsxAttribute): string | undefined {
  const init = attribute.initializer;
  if (init === undefined) return undefined;
  if (isStringLiteral(init)) return init.text;
  if (isJsxExpression(init) && init.expression && isStringLiteralLikeNode(init.expression)) {
    return init.expression.text;
  }
  return undefined;
}

function numericValue(attribute: JsxAttribute): number | undefined {
  const init = attribute.initializer;
  if (init === undefined || !isJsxExpression(init) || init.expression === undefined) return undefined;
  let expr = init.expression;
  let sign = 1;
  if (isPrefixUnaryExpression(expr) && expr.operator === SyntaxKind.MinusToken) {
    sign = -1;
    expr = expr.operand;
  }
  return isNumericLiteral(expr) ? sign * Number(expr.text) : undefined;
}

/** TypeScript's parser is a process of its own: one for the whole run, stopped at its end. */
const typescript = new API();
afterAll(() => typescript.close());

function tsxViolations(path: string, text = readFileSync(path, 'utf8')): Violation[] {
  // The parser drops a byte order mark from its text but not from its positions, which would shift every name.
  using parsed = typescript.createSourceFile(path, text.replace(/^\uFEFF/, ''));
  const source = parsed.sourceFile;
  const inUi = rel(path).startsWith('src/ui/');
  const found: Violation[] = [];
  const add = (rule: GuardRule, node: Node): void => {
    const at = node.getStart(source);
    found.push({
      path: rel(path),
      rule,
      line: source.getLineAndCharacterOfPosition(at).line + 1,
      text: node.getText(source).slice(0, 120),
    });
  };
  const visit = (node: Node): void => {
    if (isJsxOpeningElement(node) || isJsxSelfClosingElement(node)) {
      const tag = node.tagName.getText(source);
      if (!inUi && (tag === 'Skeleton' || tag === 'Loader')) add('tsx-skeleton-loader', node);
      const attributes = node.attributes.properties.filter(isJsxAttribute);
      const named = (name: string): JsxAttribute | undefined => attributes.find((a) => a.name.getText(source) === name);
      for (const attribute of attributes) {
        const name = attribute.name.getText(source);
        if (SIZE_PROPS.test(name)) {
          const n = numericValue(attribute);
          if (n !== undefined && n !== 0) add('tsx-numeric-prop', attribute);
          // A width or an icon size may be a rem length with no token yet; spacing and type may not.
          const s = attributeText(attribute);
          if (s !== undefined && STRING_LENGTH.test(s) && /^(?:fz|lh|gap|[pm][xytblrse]?)$/.test(name)) {
            add('tsx-numeric-prop', attribute);
          }
        }
        if (name === 'style') {
          const init = attribute.initializer;
          const literal = init && isJsxExpression(init) ? init.expression : undefined;
          if (literal && isObjectLiteralExpression(literal)) {
            for (const member of literal.properties) {
              if (!isPropertyAssignment(member) || !isStringLiteralLikeNode(member.initializer)) continue;
              const v = member.initializer.text;
              if (/(?:px|rem)$/.test(v) && STRING_LENGTH.test(v)) add('tsx-numeric-prop', member);
              else if (COLOUR_LITERAL.test(v)) add('tsx-colour-name', member);
            }
          }
        }
        if (name === 'color' || name === 'c') {
          const value = attributeText(attribute);
          if (value !== undefined && COLOUR_NAMES.test(value)) add('tsx-colour-name', attribute);
        }
      }
      if (attributeText(named('role') ?? ({} as JsxAttribute)) === 'alert' && (named('c') || named('color'))) {
        add('tsx-coloured-alert', node);
      }
    }
    node.forEachChild(visit);
  };
  visit(source);
  return found;
}

// ── The scan ───────────────────────────────────────────────────────────────

function scan(): Violation[] {
  const css = files(SRC, (name) => name.endsWith('.module.css')).flatMap(cssViolations);
  const tsx = TSX_DIRS.flatMap((dir) =>
    files(join(SRC, dir), (name) => name.endsWith('.tsx') && !/\.(?:browser\.)?test\.tsx$/.test(name)),
  ).flatMap((path) => tsxViolations(path));
  return [...css, ...tsx];
}

const exempt = (v: Violation): boolean => EXEMPTIONS.some((e) => e.path === v.path && e.rule === v.rule);

describe('the design-system guard', () => {
  it('reads a file that starts with a byte order mark', () => {
    const found = tsxViolations(join(SRC, 'features/seeded.tsx'), '\uFEFFexport const A = () => <Box w={3} />;');
    expect(found.map((v) => v.text)).toEqual(['w={3}']);
  });

  it('finds each kind of violation in TSX, at its line, after text that is not ASCII', () => {
    const seeded = [
      "const note = 'über → 日本語 🚦';",
      'export const A = () => (',
      '  <Box w={12} m={-4} fz="0.8rem" p={0} title="Größe → 🚦">',
      '    <Text c="red" style={{ width: "12px", color: "#fff", height: "0px" }} />',
      '    <Skeleton />',
      '    <Text role="alert" color="var(--as-danger)">…</Text>',
      '  </Box>',
      ');',
    ].join('\n');
    const found = tsxViolations(join(SRC, 'features/seeded.tsx'), seeded).map((v) => `${v.line} ${v.rule} ${v.text}`);
    expect(found).toEqual([
      '3 tsx-numeric-prop w={12}',
      '3 tsx-numeric-prop m={-4}',
      '3 tsx-numeric-prop fz="0.8rem"',
      '4 tsx-colour-name c="red"',
      '4 tsx-numeric-prop width: "12px"',
      '4 tsx-colour-name color: "#fff"',
      '5 tsx-skeleton-loader <Skeleton />',
      '6 tsx-coloured-alert <Text role="alert" color="var(--as-danger)">',
    ]);
  });

  it('finds the colour names that are kept for installed plugins only', () => {
    const seeded = 'export const A = () => <Text c="iris"><Badge color="lagoon.4" /></Text>;';
    const found = tsxViolations(join(SRC, 'features/seeded.tsx'), seeded).map((v) => v.text);
    expect(found).toEqual(['c="iris"', 'color="lagoon.4"']);

    // By any other road too, such as a variable in theme.css: only the theme, which declares them, says the names.
    const named = files(SRC, (name) => /\.(?:css|tsx?)$/.test(name) && !/\.test\.tsx?$/.test(name))
      .filter((path) => rel(path) !== 'src/theme.ts')
      .filter((path) => /\b(?:iris|lagoon)\b/.test(readFileSync(path, 'utf8')));
    expect(named.map(rel)).toEqual([]);
  });

  const violations = scan();
  const open = violations.filter((v) => !exempt(v));
  const stale = EXEMPTIONS.filter((e) => !violations.some((v) => v.path === e.path && v.rule === e.rule));
  const counts = Object.fromEntries(GUARD_RULES.map((rule) => [rule, open.filter((v) => v.rule === rule).length]));

  it('keeps an exemptions file that is well formed, with a reason for every entry', () => {
    const rules: readonly string[] = GUARD_RULES;
    const seen = new Set<string>();
    for (const e of EXEMPTIONS) {
      expect(rules, `${e.path}: unknown rule ${e.rule}`).toContain(e.rule);
      expect(e.reason.trim().length, `${e.path} ${e.rule}: a reason`).toBeGreaterThan(10);
      expect(e.path.startsWith('src/'), `${e.path}: from the project root`).toBe(true);
      const key = `${e.path} ${e.rule}`;
      expect(seen.has(key), `${key}: listed twice`).toBe(false);
      seen.add(key);
    }
  });

  it('reports what the screens still carry', () => {
    writeFileSync(
      join(ROOT, '.guard-report.json'),
      `${JSON.stringify({ enforce: GUARD_ENFORCE, counts, stale, violations: open }, null, 1)}\n`,
    );
    console.log(`design-system guard (${open.length} open, ${stale.length} stale):`, JSON.stringify(counts));
    if (!GUARD_ENFORCE) return;
    expect(open.map((v) => `${v.path}:${v.line} ${v.rule}: ${v.text}`)).toEqual([]);
    expect(stale.map((e) => `${e.path} ${e.rule}`)).toEqual([]);
  });
});
