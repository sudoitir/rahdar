import { describe, expect, it } from 'vitest';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

import { renderWithProviders } from '../test/render.tsx';
import { ListGapNotice, type ListGap } from './ListGapNotice.tsx';

const acl = (flag: string) =>
  `kafka-acls.sh --bootstrap-server <host:port> --add --allow-principal User:<account> --operation Describe ${flag}`;
const TOPICS: ListGap = {
  certain: false,
  reason: 'Shows only the topics this account may see',
  grant: 'Describe on every topic',
  snippet: acl("--topic '*'"),
};
const GROUPS: ListGap = {
  certain: false,
  reason: 'Shows only the groups this account may see',
  grant: 'Describe on every group',
  snippet: acl("--group '*'"),
};
const silent = (node: string): ListGap => ({
  certain: true,
  reason: `${node} did not answer. Its consumers are missing.`,
  grant: null,
  snippet: null,
});

describe('ListGapNotice', () => {
  it('shows nothing for a list that is whole', () => {
    const { container } = renderWithProviders(<ListGapNotice gaps={undefined} />);
    expect(container.querySelector('[data-notice]')).toBeNull();
  });

  it('opens what to grant with the keyboard, each command with its own name', async () => {
    renderWithProviders(<ListGapNotice gaps={[TOPICS, GROUPS]} />);
    expect(screen.getByRole('status')).toHaveTextContent(/topics this account may see.*groups this account may see/);
    const toggle = screen.getByRole('button', { name: 'What to grant' });
    expect(toggle).toHaveAttribute('aria-expanded', 'false');
    await userEvent.tab();
    expect(toggle).toHaveFocus();
    await userEvent.keyboard('{Enter}');
    expect(toggle).toHaveAttribute('aria-expanded', 'true');
    expect(await screen.findByRole('textbox', { name: 'Command: Describe on every topic' })).toHaveTextContent(
      TOPICS.snippet!,
    );
    expect(screen.getByRole('textbox', { name: 'Command: Describe on every group' })).toHaveTextContent(
      GROUPS.snippet!,
    );
  });

  it('names a right two lists need once, and gives no command where there is none', () => {
    const grant = { grant: 'Describe on the topics whose own rules leave this account out.', snippet: null };
    renderWithProviders(
      <ListGapNotice
        open
        gaps={[
          { ...TOPICS, ...grant },
          { ...GROUPS, ...grant },
        ]}
      />,
    );
    expect(screen.getAllByText(grant.grant)).toHaveLength(1);
    expect(screen.queryByRole('textbox')).not.toBeInTheDocument();
  });

  it('offers the next step instead of a grant when no right would help', () => {
    renderWithProviders(<ListGapNotice gaps={[silent('broker-2')]} link={<a href="#x">Connection settings</a>} />);
    expect(screen.queryByRole('button', { name: 'What to grant' })).not.toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Connection settings' })).toBeInTheDocument();
  });

  it('says what is known to be missing first, and keeps many nodes behind a button', async () => {
    renderWithProviders(<ListGapNotice gaps={[TOPICS, ...['b1', 'b2', 'b3', 'b4'].map(silent)]} />);
    const reasons = () => within(screen.getByRole('status')).getAllByRole('listitem');
    expect(reasons().map((r) => r.textContent)).toEqual(['b1', 'b2', 'b3'].map((n) => silent(n).reason));
    await userEvent.click(screen.getByRole('button', { name: 'Show 2 more' }));
    expect(reasons()).toHaveLength(5);
  });

  it('says which reason each command is for when the gaps are of several clusters', () => {
    const grant = 'Any permission on the virtual host.';
    const hosts = (cluster: string, host: string): ListGap => ({
      certain: true,
      reason: `${cluster}: 1 virtual host is hidden from this account: ${host}`,
      grant,
      snippet: `rabbitmqctl set_permissions -p '${host}'`,
    });
    const [eu, us] = [hosts('orders-eu', 'billing'), hosts('orders-us', 'returns')];
    const topics = { ...TOPICS, reason: `events: ${TOPICS.reason}` };
    renderWithProviders(<ListGapNotice open named gaps={[eu, us, topics]} />);
    expect(screen.getAllByText(grant)).toHaveLength(1);
    for (const gap of [eu, us, topics]) {
      expect(screen.getByRole('textbox', { name: `Command: ${gap.reason}` })).toHaveTextContent(gap.snippet!);
      expect(screen.getAllByText(gap.reason)).toHaveLength(2);
    }
  });
});
