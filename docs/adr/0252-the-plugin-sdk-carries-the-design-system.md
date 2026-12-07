# ADR-0252: The plugin SDK carries the design system

- **Status**: accepted
- **Date**: 2026-12-06
- **Deciders**: Mahdi Amirabdollahi
- **Amends**: [ADR-0100](0100-plugin-uis-are-module-federation-remotes.md) (the SDK's exports, and the wording on shared dependencies), [ADR-0102](0102-the-plugin-api-is-published-to-central-and-npm.md) (the package name and what a release publishes)

## Context

ADR-0249 made the tokens the only source of size, weight, colour and edge, and ADR-0250 and ADR-0251 gave the console and
its page parts a new identity. A plugin's screens use those parts through the SDK, so they follow the identity at run
time, but the author had no way to name a token, size an icon like the host's, or render a test with the host's theme.
Two older records had also drifted: ADR-0100 said plugins declare every shared library as `import: false` while it
described the host's `singleton: true`, and ADR-0102 still named the package `@artemis-studio/plugin-sdk`.

## Decision

- `web/src/sdk/index.ts` also exports `theme`, `cssVariablesResolver`, `ICON`, `tokens` and `cssVar`. `tokens` is a
  const map from a typed key to the `--as-*` custom property name, so a misspelt key fails to compile.
  `tokens.test.ts` fails when a listed name is no longer in `theme.css`, and when a token the theme declares is neither
  listed nor marked internal in that test, so the public set is decided on purpose.
- The package ships `theme.css` as `@rahdar/plugin-sdk/theme.css` (`build.mjs` copies it; `exports` and `files` name it).
  At run time a plugin still takes Mantine and the host's theme from the shared scope; the stylesheet is for tests and
  previews that render outside Rahdar.
- The npm job in `release.yml` also publishes the SDK when `web/src/ui`, `web/src/theme.ts`, `web/src/theme.css` or
  `web/src/branding.ts` changed since the version on npm.
- `examples/plugin-template/web` uses `ICON` and `cssVar`.
- **Contract.** Additive exports and restyles of an exported part do not raise `CONTRACT` (`web/src/kernel/feature.ts`) or
  `Contract.VERSION`. Removing or renaming a prop of an exported part, or a token in `tokens`, does: both rise together and the commit
  is marked breaking.

## Consequences

- A plugin's styling is typed against the same names Rahdar's own components use, and a restyle reaches it with no plugin
  change.
- A theme or UI change now publishes a new SDK, so npm gets a version more often.
- Removing a public token needs a contract bump, which makes a token worth thinking about before it is listed.

## Alternatives considered

- **Export the stylesheet only.** A plugin could not name a token without copying strings.
- **List every `--as-*` token.** Editor, diagram and shell geometry would become contract.
