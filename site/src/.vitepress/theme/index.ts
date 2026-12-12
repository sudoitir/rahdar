import DefaultTheme from 'vitepress/theme';
import type { Theme } from 'vitepress';
import Layout from './Layout.vue';
import UpgradeRelease from './UpgradeRelease.vue';
import './styles/fonts.css';
import './styles/tokens.css';
import './styles/docs.css';

/** A blog page, in any language. */
const BLOG = /^\/(?:(?:fa|zh)\/)?blog(?:\/|$)/;

export default {
  extends: DefaultTheme,
  Layout,
  enhanceApp({ app, router }) {
    // The upgrade guide fills its commands with the version being upgraded to.
    app.component('UpgradeRelease', UpgradeRelease);
    // A blog page's Content-Security-Policy is a meta tag, and a meta policy governs only the document that was
    // loaded with it (ADR-0256). VitePress moves between pages inside one document, so a move into or out of the
    // blog is a full page load: a blog page is never shown in a document that lacks its policy. The test is whether
    // the document carries the policy, not its URL: the 404 page answers a missing /blog/ path without one.
    router.onBeforeRouteChange = (href) => {
      if (typeof window === 'undefined') return;
      const to = new URL(href, window.location.href);
      // The first go() on load and a same-page link name the current page: a reload would repeat forever on a
      // page that cannot carry the policy, such as the 404 page at a missing blog address.
      if (to.pathname === window.location.pathname) return;
      const hasPolicy = document.querySelector('meta[http-equiv="Content-Security-Policy"]') !== null;
      if (BLOG.test(to.pathname) === hasPolicy) return;
      window.location.assign(to.href);
      return false;
    };
  },
} satisfies Theme;
