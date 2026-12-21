/**
 * The pages that exist in English only: the reference tree and the API problem types. `langs.ts` keeps the language
 * menu off their missing translations, and `config.ts` and `built-site.ts` send an old address under /fa/ or /zh/
 * to the English page (ADR-0276). A new English-only tree joins this pattern. The path has no leading slash and no
 * language prefix.
 */
export const ENGLISH_ONLY = /^(?:reference|problems)\//;
