# Rahdar Console design system

Rahdar's operations-console UI: Mantine 9 with Rahdar's own theme. Components are exposed on `window.Rahdar`.

## Setup

Wrap every design in `RahdarProvider` (Mantine with the Rahdar theme and fonts, plus a query client). Without it nothing is themed.

```jsx
const { RahdarProvider, Page, PageHeader, Section, Button } = window.Rahdar;
<RahdarProvider>
  <Page>
    <PageHeader title="Queues" description="Every queue on the cluster." actions={<Button>New queue</Button>} />
    <Section title="Health">…</Section>
  </Page>
</RahdarProvider>
```

`components/bundle.css` carries Mantine's styles, the Atkinson Hyperlegible fonts and the Rahdar tokens, and `components/bundle.js` the components.

## Styling idiom

No utility classes. Compose the page parts below and Mantine primitives re-exported on the same global (`Button`, `ActionIcon`, `TextInput`, `PasswordInput`, `NumberInput`, `Select`, `Switch`, `Checkbox`, `Group`, `Stack`, `SimpleGrid`, `Paper`, `Box`, `Text`, `Title`, `Badge`, `Anchor`, `Code`, `Tooltip`). Where custom CSS is unavoidable, use semantic tokens, never raw colours: `var(--as-surface)`, `var(--as-border)`, `var(--as-accent)`, `var(--as-danger)`, `var(--as-ok)`, `var(--as-focus-ring)`, `var(--as-row-h)`. Use logical properties (`inline-start`, `block-end`), never `left`/`right`. Desktop only.

## Building a screen

- One `Page` per screen; `PageHeader` is its only h1; group content in `Section`; controls above a table in `Toolbar`.
- Every table is `DataTable` with column objects (`id`, `header`, `accessor`, `kind`, `priority`), never pixel widths. `variant="static"` for a small read-only set.
- Four outcomes everywhere: `LoadingState`, `EmptyState` (`empty`, `filtered`, `unreachable`), `ErrorState` (never a red Alert), then the data.
- Colour is never the only signal: state goes in words (`StatusBadge` tone neutral/info/warning/danger); a healthy view is near-monochrome.
- Destructive actions confirm by press-and-hold: `ConfirmDialog tone="danger"` renders `HoldToConfirm`. Name the action and its count in `confirmLabel`.
- A control the cluster cannot support stays visible and disabled inside `CapabilityGate` with the reason (`CapabilityReason` shows the broker.xml snippet). An unknown capability stays enabled.
- Every input has a visible label; paired fields go in `FieldRow`.

## Where to look

`components/bundle.css` and `tokens.css` for the real styles and tokens, `components/index.d.ts` for props, `components/<Name>/README.md` for each component's usage.
