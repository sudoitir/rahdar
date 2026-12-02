# QA: the template's estate page (Notes across clusters)

Stack: `just qa-up est40 18140` with `QA_JAR` set to this branch's production jar, and the template built from
this branch and signed with a throwaway key, then trusted, uploaded and activated through the API. Notes were added
on two seeded clusters. The sweep ran on a temporary route entry for `/p/acme-notes`, with data
`/p/acme-notes/clusters` and empty `[]`. The entry was not committed, because the route exists only while the
template is installed.

Matrix: widths 1920, 1440, 1280 and zoom 200%; light, dark, and system once; states default, loading, error, empty and
forbidden (the read-only account). 45 captures, 0 failed: axe (wcag2a, 2aa, 21aa, 22aa), page and table overflow,
CLS at most 0.01, no CSP violation, no console error, no foreign request.

Reviewed by eye: 1440 light and dark default, 1440 light empty, 1440 dark forbidden.

- Default: the estate sidebar lists Notes under Plugins with the current row marked. The breadcrumb reads
  Estate › Plugins › Notes. The table lists demo 1, events 4, rabbit 0, ordered by name, with the counts in tabular
  figures at the end edge.
- Empty: the teaching empty state names the permission and who grants it.
- Forbidden: the sidebar entry is locked, as Administration and Settings are for that account, and the page
  shows Rahdar's refusal, not an empty table.

No findings.
