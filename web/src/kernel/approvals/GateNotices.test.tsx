import { describe, expect, it } from 'vitest';
import { http, HttpResponse } from 'msw';
import { screen } from '@testing-library/react';

import { renderWithProviders } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';
import { GateNotices } from './GateNotices.tsx';

const status = (ungatedReplicas: number, enforcing = true) =>
  server.use(
    http.get('*/api/v1/gate/status', () =>
      HttpResponse.json({
        armed: enforcing,
        providerId: enforcing ? 'builtin' : null,
        attached: enforcing,
        breakGlass: false,
        enforcing,
        approvers: 2,
        quorate: true,
        ungatedReplicas,
      }),
    ),
  );

describe('GateNotices', () => {
  it('counts the instances that ignore the policies, and says what to do', async () => {
    status(2);
    renderWithProviders(<GateNotices />);
    expect(await screen.findByText('2 instances run changes without approval')).toBeInTheDocument();
    expect(screen.getByText(/Upgrade or stop them\./)).toBeInTheDocument();
  });

  it.each([
    ['every instance knows them', 0, true],
    ['there is no policy', 1, false],
  ])('says nothing when %s', async (_name, count, enforcing) => {
    status(count, enforcing);
    renderWithProviders(<GateNotices />);
    // Long enough for the status to have been read.
    await new Promise((resolve) => setTimeout(resolve, 150));
    expect(screen.queryByText(/without approval/)).not.toBeInTheDocument();
  });
});
