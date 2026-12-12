# ADR-0256: Blog pages carry a Content-Security-Policy

- **Status**: accepted
- **Date**: 2026-12-12
- **Deciders**: Mahdi Amirabdollahi

## Context

[ADR-0255](0255-a-post-may-link-to-its-sources.md) keeps a blog post from loading anything from another origin by
reading its Markdown before the build (decision 4) and the rendered pages after it (decision 5). Reading is a
filter: a re-review found ways past both that read nothing wrong. An inline event handler
(`<img onerror="this.src='https:/'+'/…'">`) and a `javascript:` URL build a request at run time, and Vue's double-brace interpolation is
compiled inside inline code and between the fence lines of an HTML block, so no pattern over the text or
the HTML sees the URL. The site is static hosting with no control over response headers.

## Decision

1. **Every built blog page** (`blog/`, `fa/blog/`, `zh/blog/`) carries a
   `<meta http-equiv="Content-Security-Policy">`, written by `transformHtml` in `site/src/.vitepress/config.ts`
   (`withBlogCsp`) immediately after `<meta charset>`, from the one constant in `site/scripts/blog-csp.ts`:
   `default-src 'self'; img-src 'self' data: https://rahdar.dev; media-src 'self' https://rahdar.dev; font-src 'self';
   style-src 'self' 'unsafe-inline'; script-src 'self' 'unsafe-inline'; connect-src 'self'; frame-src 'none';
   object-src 'none'; base-uri 'self'; form-action 'self'`.
   A browser then refuses a load from another origin whatever the page's script builds. This is the backstop for
   [ADR-0255](0255-a-post-may-link-to-its-sources.md) decision 5, which it does not replace.
2. **`check-built-origins.ts` fails** when a built blog page lacks that meta with exactly that policy, or when it is
   not the first element of the head after `<meta charset>`.
3. **The Markdown check refuses more.** `post-origins.ts` refuses any attribute whose name starts with `on`, any
   `javascript:`, `vbscript:` or `data:text/html` URL in an attribute or a Markdown link, and Vue's double-brace
   interpolation anywhere in a post (code included, since Vue reads it there too). It also refuses the frontmatter
   keys `head`, `layout`, `hero` and `features`, which VitePress turns into markup (a `head` entry writes a tag, a
   script included, into the page). It also refuses the elements `<link>`, `<meta>`, `<base>`, `<iframe>`, `<object>`,
   `<embed>`, `<form>` and `<portal>`: a post needs none, and `<link rel="preconnect">` and `dns-prefetch` open a
   connection outside any CSP directive, so only the checks stop them. Attribute values are decoded and stripped of
   control characters and whitespace, then resolved against the page, as a browser does, before they are judged. No
   existing post used any of them. The blog index is the
   site's own page and is not held to these.
4. **A meta tag, not a header.** The site is served statically and sets no headers. A meta policy applies only to
   what follows it in the document. VitePress's `transformHead` output lands after the config head, the frontmatter
   head, the stylesheets and the app script, so the policy is injected with `transformHtml` right after
   `<meta charset>` (which must stay within the first 1024 bytes). It does not support `frame-ancestors` or
   `report-uri`: the site cannot stop being framed or collect violation reports this way.
5. **`'unsafe-inline'` for scripts and styles** stays, because VitePress writes inline theme scripts into every
   page and a hash per page would need a build step this site does not have. The policy therefore limits where
   loads go, not whether inline script runs.

6. **A move into or out of the blog is a full page load.** A meta policy governs only the document that was loaded
   with it, and VitePress moves between pages inside one document, so a blog page reached by a click from a guide
   would otherwise run without its policy. The theme's `router.onBeforeRouteChange` (`site/src/.vitepress/theme/index.ts`)
   loads the target page in full whenever the target is a blog page and the current document has no policy, or the
   target is not a blog page and the current document has one. It tests the document, not its URL, because the 404
   page answers a missing `/blog/` path without a policy. A move to the page already shown never reloads, so a
   page that cannot carry the policy, such as that 404 page, does not reload itself.

## Consequences

- A request to another origin from a blog page is blocked by the browser, also one no check foresaw, with one
  exception: `preconnect` and `dns-prefetch` hints are outside CSP, so the Markdown check refuses the `<link>` element
  and the built check refuses such a hint pointing off-origin.
- Links out are unaffected: navigation is not governed by these directives.
- Anything a blog page legitimately loads from another origin now needs a change to the policy and to this record.
- A page opened by a browser without CSP support (rare) has only the checks of [ADR-0255](0255-a-post-may-link-to-its-sources.md).

## Alternatives considered

- **Response headers.** Rejected: static hosting offers none, and a policy that depends on the host is not in the repo.
- **A nonce or hashes instead of `'unsafe-inline'`.** Rejected for now: VitePress emits its inline scripts without one.
- **Only stronger Markdown checks.** Rejected: a check that reads text cannot see a URL built at run time.
