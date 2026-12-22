/**
 * Nothing turns a string into markup (ADR-0168). Rahdar's CSP refuses these sinks at run time (Trusted Types); this
 * stops them at review. The one place HTML is rendered is the code highlighter, inside Mantine, behind
 * `ui/trustedTypes.ts`. A real exception is an inline disable with its reason, never an allow-list here.
 */
const RAW_HTML = 'Render text, or highlight code through CodeHighlight. Never set raw HTML.';

const SINKS = {
  "JSXAttribute[name.name='dangerouslySetInnerHTML']": RAW_HTML,
  "Property[key.name='dangerouslySetInnerHTML']": RAW_HTML,
  "AssignmentExpression[left.type='MemberExpression'][left.property.name=/^(innerHTML|outerHTML)$/]":
    'Assigning HTML to an element is an XSS sink. Build elements, or render text.',
  "CallExpression[callee.property.name='insertAdjacentHTML']":
    'insertAdjacentHTML is an XSS sink. Build elements, or render text.',
  "CallExpression[callee.object.name='document'][callee.property.name=/^write(ln)?$/]":
    'document.write is an XSS sink.',
};

export default {
  meta: { name: 'rahdar' },
  rules: {
    'no-raw-html': {
      create: (context) =>
        Object.fromEntries(
          Object.entries(SINKS).map(([selector, message]) => [selector, (node) => context.report({ node, message })]),
        ),
    },
  },
};
