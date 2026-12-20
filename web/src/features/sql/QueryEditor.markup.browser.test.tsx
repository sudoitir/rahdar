import { useState } from 'react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { userEvent } from 'vitest/browser';
import { render, screen, waitFor } from '@testing-library/react';
import { MantineProvider } from '@mantine/core';

import type { CompletionData } from './completion.ts';
import { QueryEditor } from './QueryEditor.tsx';

// The browser project is served with Rahdar's Trusted Types directives (vitest.config.ts). SQL with markup
// in a literal must go in and come out unchanged without the page's policy refusing anything (ADR-0168).
let violations: SecurityPolicyViolationEvent[];
const onViolation = (event: SecurityPolicyViolationEvent) => violations.push(event);

beforeEach(() => {
  violations = [];
  document.addEventListener('securitypolicyviolation', onViolation);
});
afterEach(async () => {
  await new Promise((resolve) => setTimeout(resolve));
  document.removeEventListener('securitypolicyviolation', onViolation);
});

const completion: CompletionData = {
  catalogue: undefined,
  clusters: [],
  subscriptions: async () => [],
  fields: async () => ({ items: [], sampled: 0, clusters: 0 }),
  scope: () => null,
  source: () => '*',
};

function Harness({ onEscape = vi.fn(), initial = '' }: { onEscape?: () => void; initial?: string }) {
  const [text, setText] = useState(initial);
  const [folded, setFolded] = useState(false);
  return (
    <MantineProvider>
      <button type="button" onClick={() => setFolded((f) => !f)}>
        toggle fold
      </button>
      <QueryEditor
        value={text}
        onChange={setText}
        onRun={vi.fn()}
        onTail={vi.fn()}
        onStop={vi.fn()}
        onEscape={onEscape}
        completion={completion}
        folded={folded}
      />
      <button type="button">after the editor</button>
    </MantineProvider>
  );
}

describe('QueryEditor under Trusted Types', () => {
  it('takes SQL with markup in a literal and hands it back unchanged', async () => {
    const onChange = vi.fn();
    const { container } = render(
      <MantineProvider>
        <QueryEditor
          value=""
          onChange={onChange}
          onRun={vi.fn()}
          onTail={vi.fn()}
          onStop={vi.fn()}
          onEscape={vi.fn()}
          completion={completion}
        />
      </MantineProvider>,
    );

    await userEvent.click(screen.getByRole('textbox', { name: 'Query' }));
    await userEvent.keyboard("select * from subscriptions where name = '<b>&amp;</b>'");
    await waitFor(() => expect(onChange).toHaveBeenCalled());
    expect(onChange.mock.lastCall?.[0]).toContain("'<b>&amp;</b>'");
    expect(container.querySelector('b, script, img')).toBeNull();
    expect(violations).toEqual([]);
  });
});

describe('QueryEditor fold and keys', () => {
  it('keeps an edit through a fold and an unfold', async () => {
    render(<Harness initial="SELECT * FROM a" />);
    await userEvent.click(screen.getByRole('textbox', { name: 'Query' }));
    await userEvent.keyboard(' WHERE x = 1');
    await userEvent.click(screen.getByRole('button', { name: 'toggle fold' }));
    expect(screen.queryByRole('textbox', { name: 'Query' })).toBeNull();
    await userEvent.click(screen.getByRole('button', { name: 'toggle fold' }));
    expect(screen.getByRole('textbox', { name: 'Query' }).textContent).toBe('SELECT * FROM a WHERE x = 1');
  });

  it('leaves the editor on Tab after Escape, and says so', async () => {
    const onEscape = vi.fn();
    render(<Harness onEscape={onEscape} />);
    await userEvent.click(screen.getByRole('textbox', { name: 'Query' }));
    await userEvent.keyboard('{Escape}');
    expect(onEscape).toHaveBeenCalledTimes(1);
    expect(await screen.findByText('Tab now moves focus out of the editor')).toBeInTheDocument();
    await userEvent.keyboard('{Tab}');
    expect(document.activeElement).not.toBe(screen.getByRole('textbox', { name: 'Query' }));
  });
});
