import DefaultTheme from 'vitepress/theme';
import type { Theme } from 'vitepress';
import Layout from './Layout.vue';
import './styles/fonts.css';
import './styles/tokens.css';
import './styles/docs.css';

/** A blog page, in any language. */
const BLOG = /^\/(?:(?:fa|zh)\/)?blog(?:\/|$)/;

export default {
  extends: DefaultTheme,
  Layout,
  enhanceApp({ router }) {
    // A blog page's Content-Security-Policy is a meta tag, and a meta policy governs only the document that was
    // loaded with it (ADR-0256). VitePress moves between pages inside one document, so a move into or out of the
    // blog is a full page load: a blog page is never shown in a document that lacks its policy.
    router.onBeforeRouteChange = (href) => {
      if (typeof window === 'undefined') return;
      const to = new URL(href, window.location.href);
      if (BLOG.test(to.pathname) === BLOG.test(window.location.pathname)) return;
      window.location.assign(to.href);
      return false;
    };
  },
} satisfies Theme;
