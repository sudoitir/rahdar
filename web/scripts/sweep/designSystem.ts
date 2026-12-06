/**
 * The design-system page's routes for the screenshot sweep: one per part and state, read from the gallery's own list
 * (`src/ui/gallery/registry.ts`), so a part cannot be left out of the sweep. A shared component with no entry in
 * that list, and no reason to be left out of it, stops the sweep before it starts and is named (ADR-0249).
 *
 * The scan reads the exports of `src/ui` and of the plugin SDK's `src/sdk/index.ts` with the TypeScript parser, as the
 * design-system guard does, and counts a component as an export whose name is PascalCase.
 */
import { readdirSync, readFileSync } from 'node:fs';
import { join } from 'node:path';
import ts from 'typescript';

import { GALLERY, NON_VISUAL } from '../../src/ui/gallery/registry.ts';

const SRC = join(import.meta.dirname, '..', '..', 'src');

const isComponentName = (name: string): boolean => /^[A-Z][a-z]/.test(name) && !name.endsWith('Props');

function parse(path: string): ts.SourceFile {
  return ts.createSourceFile(path, readFileSync(path, 'utf8'), ts.ScriptTarget.Latest, true, ts.ScriptKind.TSX);
}

/** The value exports of a source file, by name: declarations, and the names of an `export { … }` that are not types. */
function valueExports(path: string): string[] {
  const names: string[] = [];
  for (const statement of parse(path).statements) {
    const modifiers = ts.canHaveModifiers(statement) ? ts.getModifiers(statement) : undefined;
    const exported = modifiers?.some((m) => m.kind === ts.SyntaxKind.ExportKeyword) ?? false;
    if (exported && ts.isFunctionDeclaration(statement) && statement.name) names.push(statement.name.text);
    if (exported && ts.isClassDeclaration(statement) && statement.name) names.push(statement.name.text);
    if (exported && ts.isVariableStatement(statement)) {
      for (const declaration of statement.declarationList.declarations) {
        if (ts.isIdentifier(declaration.name)) names.push(declaration.name.text);
      }
    }
    if (ts.isExportDeclaration(statement) && !statement.isTypeOnly && statement.exportClause) {
      if (ts.isNamedExports(statement.exportClause)) {
        for (const specifier of statement.exportClause.elements) {
          if (!specifier.isTypeOnly) names.push(specifier.name.text);
        }
      }
    }
  }
  return names;
}

/** Every component export of `src/ui` (tests and the gallery itself excluded) and of the SDK. */
export function sharedComponents(): string[] {
  const files = readdirSync(join(SRC, 'ui'), { recursive: true, encoding: 'utf8' })
    .filter((name) => name.endsWith('.tsx') && !/\.(?:browser\.)?test\.tsx$/.test(name) && !name.startsWith('gallery'))
    .map((name) => join(SRC, 'ui', name));
  files.push(join(SRC, 'sdk', 'index.ts'));
  return [...new Set(files.flatMap(valueExports).filter(isComponentName))].sort();
}

/** What is wrong with the list: components with no entry, and entries or exceptions that name nothing that exists. */
export function galleryProblems(): string[] {
  const found = new Set(sharedComponents());
  const covered = new Set<string>(GALLERY.flatMap((part) => part.covers));
  const problems: string[] = [];
  for (const name of found) {
    if (!covered.has(name) && !(name in NON_VISUAL)) {
      problems.push(
        `${name} is a shared component with no entry in ui/gallery/registry.ts (or a reason in NON_VISUAL)`,
      );
    }
  }
  for (const part of GALLERY) {
    for (const name of part.covers) {
      if (!found.has(name)) problems.push(`${part.id} covers ${name}, which no longer exists`);
    }
    const stateCount: number = part.states.length;
    if (stateCount === 0) problems.push(`${part.id} has no state`);
  }
  for (const name of Object.keys(NON_VISUAL)) {
    if (!found.has(name)) problems.push(`NON_VISUAL names ${name}, which no longer exists`);
    if (covered.has(name)) problems.push(`${name} is both covered and in NON_VISUAL`);
  }
  return problems;
}

/** One route per part and state, in the shape of `RouteSpec`; throws, naming each part that is missing. */
export function designSystemRoutes(): { area: string; id: string; path: string; busy?: true }[] {
  const problems = galleryProblems();
  if (problems.length > 0) throw new Error(`design system: ${problems.join('; ')}`);
  return GALLERY.flatMap((part) =>
    part.states.map((state) => ({
      area: 'design-system',
      id: `${part.id}--${state.id}`,
      path: `/design-system?part=${part.id}&state=${state.id}`,
      ...('busy' in state && state.busy ? { busy: true as const } : {}),
    })),
  );
}
