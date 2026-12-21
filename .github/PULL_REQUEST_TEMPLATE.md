<!-- One logical change per PR. -->

## What and why

<!-- What changes, and the reason. Link the issue. -->

Closes #

## Checklist

<!-- CI checks formatting, tests, the image, the site and new vulnerabilities; these it cannot. -->

- [ ] Commit subject follows Conventional Commits, and the body is written for
      someone upgrading — it is published as the release note (`just changelog`)
- [ ] New behaviour has a test at the user's altitude
- [ ] New Liquibase changeset (no edits to released ones)
- [ ] No raw colour/spacing literals in frontend components; logical CSS
      properties only
- [ ] Product name not hard-coded outside `Branding.java` / `web/src/branding.ts`
