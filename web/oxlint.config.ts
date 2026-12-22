import { join } from 'node:path';
import { defineConfig } from 'oxlint';

import { boundaryPolicies, boundarySettings } from './lint/boundaries.ts';

const here = import.meta.dirname;

export default defineConfig({
  ignorePatterns: ['dist', 'node_modules', 'packages/*/dist', 'coverage', '/public', '.sweep', '.vitest'],
  options: { reportUnusedDisableDirectives: 'error' },
  plugins: ['eslint', 'typescript', 'react', 'oxc'],
  jsPlugins: [
    { name: 'boundaries', specifier: join(here, 'node_modules/eslint-plugin-boundaries/dist/index.js') },
    { name: 'rahdar', specifier: join(here, 'lint/no-raw-html.js') },
  ],
  settings: boundarySettings,
  env: { browser: true, es2022: true },
  categories: { correctness: 'error' },
  rules: {
    // Recommended by ESLint and typescript-eslint, and outside Oxlint's correctness category.
    'eslint/no-case-declarations': 'error',
    'eslint/no-empty': 'error',
    'eslint/no-fallthrough': 'error',
    'eslint/no-prototype-builtins': 'error',
    'eslint/no-regex-spaces': 'error',
    'eslint/no-unexpected-multiline': 'error',
    'eslint/no-useless-assignment': 'error',
    'eslint/preserve-caught-error': 'error',
    'eslint/no-var': 'error',
    'eslint/prefer-const': 'error',
    'eslint/prefer-rest-params': 'error',
    'eslint/prefer-spread': 'error',
    'typescript/ban-ts-comment': 'error',
    'eslint/no-array-constructor': 'error',
    'typescript/no-empty-object-type': 'error',
    'typescript/no-namespace': 'error',
    'typescript/no-require-imports': 'error',
    'typescript/no-unnecessary-type-constraint': 'error',
    'typescript/no-unsafe-function-type': 'error',
    'eslint/no-unused-expressions': 'error',
    // Oxlint's own defaults pass a name that starts with an underscore and a value used only as a type.
    'eslint/no-unused-vars': [
      'error',
      { varsIgnorePattern: '^$', argsIgnorePattern: '^$', reportVarsOnlyUsedAsTypes: true },
    ],
    // The hook rules only; the React Compiler's rules are a separate adoption.
    'react/error-boundaries': 'off',
    'react/globals': 'off',
    'react/immutability': 'off',
    'react/incompatible-library': 'off',
    'react/preserve-manual-memoization': 'off',
    'react/purity': 'off',
    'react/refs': 'off',
    'react/set-state-in-effect': 'off',
    'react/set-state-in-render': 'off',
    'react/static-components': 'off',
    'react/use-memo': 'off',
    'react/void-use-memo': 'off',
    'react/rules-of-hooks': 'error',
    'react/exhaustive-deps': 'warn',
    'react/only-export-components': ['warn', { allowConstantExport: true }],
    'typescript/no-explicit-any': 'error',
    'eslint/no-eval': 'error',
    'eslint/no-implied-eval': 'error',
    'eslint/no-new-func': 'error',
    'eslint/no-script-url': 'error',
    'rahdar/no-raw-html': 'error',
  },
  overrides: [
    {
      files: ['src/**/*.{ts,tsx}'],
      rules: {
        // A folder that is no module would otherwise be skipped without a word.
        'boundaries/no-unknown-dependencies': 'error',
        'boundaries/dependencies': ['error', { default: 'disallow', policies: boundaryPolicies }],
      },
    },
    {
      // Test files and helpers export non-components, use Node globals and feed `javascript:` addresses to the code
      // that must refuse them.
      files: ['src/test/**', '**/*.test.{ts,tsx}'],
      env: { node: true },
      rules: { 'react/only-export-components': 'off', 'eslint/no-script-url': 'off' },
    },
  ],
});
