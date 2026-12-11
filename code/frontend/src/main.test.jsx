import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest';
import { waitFor } from '@testing-library/react';
import { bootstrap } from './main.jsx';
import * as keycloakAuth from '@shell/auth/keycloak';
import * as apiClientModule from '@shared/api/client';

vi.mock('@shell/auth/keycloak', () => ({
  initAuth: vi.fn(),
  getValidToken: vi.fn(),
}));

vi.mock('@shared/api/client', () => ({
  setTokenProvider: vi.fn(),
  apiClient: {
    get: vi.fn(),
    post: vi.fn(),
  },
}));

vi.mock('@shell/store', () => ({
  store: {
    getState: vi.fn().mockReturnValue({}),
    dispatch: vi.fn(),
    subscribe: vi.fn().mockReturnValue(() => {}),
  },
}));

vi.mock('@shell/AppShell', () => ({
  AppShell: () => <div data-testid="app-shell">App Shell</div>,
}));

vi.mock('@core', () => ({
  publicRoutes: [
    { path: '/invitations/accept', element: null },
    { path: '/approvals/email-action', element: null },
    { path: '/public/payslips', element: null },
  ],
}));

vi.mock('@payroll', () => ({
  publicRoutes: [
    { path: '/public/payslips', element: null },
  ],
}));

describe('main.jsx bootstrap', () => {
  let container;
  let rootInstance;

  beforeEach(() => {
    vi.clearAllMocks();
    container = document.createElement('div');
    container.id = 'root';
    document.body.appendChild(container);
  });

  afterEach(() => {
    if (rootInstance) {
      rootInstance.unmount();
      rootInstance = null;
    }
    if (container && container.parentNode) {
      container.parentNode.removeChild(container);
    }
  });

  it('at /invitations/accept, initAuth is NOT called and the public page renders', async () => {
    rootInstance = await bootstrap(container, '/invitations/accept');

    expect(keycloakAuth.initAuth).not.toHaveBeenCalled();
    expect(apiClientModule.setTokenProvider).not.toHaveBeenCalled();
    expect(container.querySelector('[data-testid="app-shell"]')).toBeNull();
  });

  it('at /public/payslips, initAuth is NOT called and the public payslip page renders', async () => {
    rootInstance = await bootstrap(container, '/public/payslips');

    expect(keycloakAuth.initAuth).not.toHaveBeenCalled();
    expect(apiClientModule.setTokenProvider).not.toHaveBeenCalled();
    expect(container.querySelector('[data-testid="app-shell"]')).toBeNull();
  });

  it('at /invitations/accept/ (trailing slash), the public page still renders without sign-in (D-62)', async () => {
    rootInstance = await bootstrap(container, '/invitations/accept/');

    expect(keycloakAuth.initAuth).not.toHaveBeenCalled();
    expect(container.querySelector('[data-testid="app-shell"]')).toBeNull();
  });

  it('at /public/payslips, initAuth is NOT called and the public page renders (Defect #7, E-10a)', async () => {
    rootInstance = await bootstrap(container, '/public/payslips');

    expect(keycloakAuth.initAuth).not.toHaveBeenCalled();
    expect(apiClientModule.setTokenProvider).not.toHaveBeenCalled();
    expect(container.querySelector('[data-testid="app-shell"]')).toBeNull();
  });

  it('at /public/payslips/ (trailing slash), the public page still renders without sign-in', async () => {
    rootInstance = await bootstrap(container, '/public/payslips/');

    expect(keycloakAuth.initAuth).not.toHaveBeenCalled();
    expect(container.querySelector('[data-testid="app-shell"]')).toBeNull();
  });

  it('at /approvals/email-action, initAuth is NOT called and the public page renders', async () => {
    rootInstance = await bootstrap(container, '/approvals/email-action');

    expect(keycloakAuth.initAuth).not.toHaveBeenCalled();
    expect(apiClientModule.setTokenProvider).not.toHaveBeenCalled();
    expect(container.querySelector('[data-testid="app-shell"]')).toBeNull();
  });

  it('at /, initAuth IS called and the application shell renders', async () => {
    keycloakAuth.initAuth.mockResolvedValueOnce(true);

    rootInstance = await bootstrap(container, '/');

    expect(keycloakAuth.initAuth).toHaveBeenCalled();
    expect(apiClientModule.setTokenProvider).toHaveBeenCalledWith(keycloakAuth.getValidToken);
    await waitFor(() => {
      expect(container.querySelector('[data-testid="app-shell"]')).not.toBeNull();
    });
  });
});
