---
title: Privacy
seoTitle: "Privacy on rahdar.dev: no analytics, no cookies"
description: What this site stores in your browser, what GitHub logs as its host, what the maintainer sees of searches, and how to ask about any of it.
---

# Privacy

This page is about the website rahdar.dev. It has no analytics, no advertising, no cookies, no accounts and no forms.

The Rahdar console you install is separate: it runs on your own servers and keeps its data in your own database.

## What stays in your browser {#in-your-browser}

The site keeps a few settings in your browser's own storage. They are not sent anywhere, and clearing the data of this
site removes them.

| What | When it is written | How long it stays |
| --- | --- | --- |
| Light, dark or automatic mode | You open the first page | Until you clear it |
| Whether search shows details | You open the search box | Until you clear it |
| The last search words | You type in the search box | Until you close the tab |
| The time of an automatic reload | A page fails to load after an update of the site | Until you close the tab |

Search runs in your browser, on an index it downloads from this site. What you type is not sent.

## What GitHub sees {#github}

GitHub Pages hosts this site. GitHub [logs the IP address of visitors for security](https://docs.github.com/en/pages/getting-started-with-github-pages/what-is-github-pages#data-collection),
under the [GitHub Privacy Statement](https://docs.github.com/en/site-policy/privacy-policies/github-general-privacy-statement).
The maintainer of this site cannot read those logs.

Pages load their scripts, styles, fonts and pictures from rahdar.dev only. There is one exception: the
[upgrade guide](/guide/upgrading) asks `api.github.com` for the list of Rahdar releases, so that its commands name the
newest one. That request carries no cookies.

An installed Rahdar can also make the browser of an administrator read the release list on this site, once a day.
[How the update check works](/guide/upgrading#how-the-update-check-works) says how to turn it off.

## Search statistics {#search-statistics}

Google Search Console tells the maintainer how often this site appears in Google and is clicked: counts for each page,
search phrase, country and device. It does not say who searched.

A private reporting tool reads Search Console data for this site only, read-only. It is used to decide what to write and
what to correct here.

When a page changes, its public address is sent to search engines through [IndexNow](https://www.indexnow.org/). Nothing
about visitors is sent.

## Questions {#questions}

Open an [issue on GitHub](https://github.com/sudoitir/rahdar/issues). If it should not be public, report it privately as
the [security policy](https://github.com/sudoitir/rahdar/security/policy) describes.

The [history of this page](https://github.com/sudoitir/rahdar/commits/main/site/src/privacy.md) shows every change to it.
