import { describe, expect, it } from 'vitest';

import { namingRuleProblem } from './namingRuleGrammar.ts';

describe('the naming rule grammar', () => {
  it.each(['{origin}.dlq', 'dlq-{origin}', 'error.{origin}.{group}', '{origin}_dead-letter', '{origin}.x'])(
    'allows %s',
    (pattern) => expect(namingRuleProblem(pattern)).toBeNull(),
  );

  it.each([
    ['orders.failed', "Use {origin} once, where the original topic's name goes."],
    ['{origin}{origin}.dlq', "Use {origin} once, where the original topic's name goes."],
    ['{origin}.{group}.{group}', 'Use {group} at most once.'],
    ['{origin}{group}.dlq', 'Put at least one character between {origin} and {group}.'],
    ['{group}{origin}.dlq', 'Put at least one character between {origin} and {group}.'],
    ['{origin}', "Add the characters that make it a dead-letter topic's name, such as .dlq."],
    ['{origin}{group}', 'Put at least one character between {origin} and {group}.'],
    ['{origin}.dlq!', 'Use only letters, digits, dots, hyphens, underscores, {origin} and {group}.'],
    ['(.*)+{origin}', 'Use only letters, digits, dots, hyphens, underscores, {origin} and {group}.'],
    ['{origin}/dlq', 'Use only letters, digits, dots, hyphens, underscores, {origin} and {group}.'],
    [`{origin}${'a'.repeat(113)}`, 'Keep the pattern to 120 characters.'],
  ])("refuses %s with the server's words", (pattern, message) => expect(namingRuleProblem(pattern)).toBe(message));

  it('allows a pattern of exactly 120 characters', () => {
    expect(namingRuleProblem(`{origin}.${'a'.repeat(111)}`)).toBeNull();
  });

  it('checks the length before anything else', () => {
    expect(namingRuleProblem('!'.repeat(121))).toBe('Keep the pattern to 120 characters.');
  });
});
