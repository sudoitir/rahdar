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

1. **A post may link out.** A Markdown link (`[text](https://…)`) to any origin is allowed. It is navigation: the
   page loads nothing from that origin.
2. **Code is not an origin.** URLs inside fenced or inline code (`https://rahdar.example.com/mcp`,
   `http://rabbit1:15672`) are examples and are not checked.
3. **Everything else is still refused.** A URL outside the allowlist in an image (`![…](https://…)`), in raw HTML
   (`src=`, `href=` in an element, an `<iframe>`), as an autolink or as bare text fails the build, as before.
   ADR-0247's rule that a post adds no CDN image, script or embed is unchanged.

## Consequences

- Comparison posts and posts that quote vendor documentation link to the pages they cite, dated in the text.
- An outbound link can rot. A post states the day its claims were checked, as ADR-0247 already asks.
- The check now strips code and Markdown links before it looks for origins, so a URL hidden in raw HTML is still
  caught.

## Alternatives considered

- **Cite sources without links.** Rejected: a reader cannot check a claim they cannot reach.
- **Add every cited origin to the allowlist.** Rejected: the allowlist would grow with each post and would also
  allow images and embeds from those origins.
