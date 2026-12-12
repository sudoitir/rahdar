# ADR-0255: A post may link to its sources

- **Status**: accepted
- **Date**: 2026-12-12
- **Deciders**: Mahdi Amirabdollahi

## Context

[ADR-0247](0247-the-site-has-a-blog-with-an-atom-feed-and-no-third-party-origins.md) keeps third-party origins off
the site: "a post cannot add a CDN image, a script or an embed". `check-home.ts` enforced that by refusing any
URL outside its allowlist anywhere in a post's Markdown, which also refused an ordinary hyperlink and an example
host inside a code block. Neither loads anything. A post that compares Rahdar with another tool, or quotes a
broker's documentation, has to cite its source, and a reader has to be able to follow the citation; an
unlinked claim about someone else's product is worse for the reader and for the other project.

## Decision

1. **A post may link out.** A plain Markdown link (`[text](https://…)`) to any origin is allowed. It is navigation: the
   page loads nothing from that origin. A link whose text holds an image (`[![badge](…)](…)`) or HTML is not a plain
   link, and is checked like the rest.
2. **Code is not an origin.** URLs inside fenced or inline code (`https://rahdar.example.com/mcp`,
   `http://rabbit1:15672`) are examples and are not checked.
3. **Everything else is still refused.** A URL outside the allowlist in an image (`![…](https://…)`), in raw HTML
   (any URL inside an HTML tag: `src`, `srcset`, `href`, `<script>`, `<iframe>`), as an autolink or as bare text
   fails the build, as before. ADR-0247's rule that a post adds no CDN image, script or embed is unchanged.
4. **HTML is read before anything is stripped.** VitePress renders HTML anywhere in a post, also inside link text,
   around backticks in an attribute, and inside an HTML block that contains fence lines. So `site/scripts/post-origins.ts`
   reads every HTML tag in the text exactly as written first, and only then removes code and plain links and reads
   what is left. `post-origins.test.ts` holds one case for each of those inputs and for the allowed ones, and runs in
   `npm run build`.
5. **The built pages are checked too.** After the build, `check-built-origins.ts` reads every rendered blog page in
   every language and fails when a `src`, `srcset`, `data` or `poster`, or a `<link href>`, names an origin other
   than rahdar.dev. A way of writing HTML that the Markdown check does not foresee cannot ship.

## Consequences

- Comparison posts and posts that quote vendor documentation link to the pages they cite, dated in the text.
- An outbound link can rot. A post states the day its claims were checked, as ADR-0247 already asks.
- A URL hidden in raw HTML is still caught: HTML tags are read before code and links are stripped, and the rendered
  pages are checked again after the build. A sample of HTML with a foreign URL inside a code block is refused too;
  write it without the scheme or with an example host on the allowlist.

## Alternatives considered

- **Cite sources without links.** Rejected: a reader cannot check a claim they cannot reach.
- **Add every cited origin to the allowlist.** Rejected: the allowlist would grow with each post and would also
  allow images and embeds from those origins.
