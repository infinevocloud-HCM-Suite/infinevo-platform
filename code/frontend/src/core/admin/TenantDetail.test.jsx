import { describe, it, expect, vi, beforeEach } from 'vitest';
import { render, screen, fireEvent, waitFor, within } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { Provider } from 'react-redux';
import { configureStore } from '@reduxjs/toolkit';
import { TenantDetail, INVITATION_FORM_PATH } from './TenantDetail.jsx';
import impersonationReducer, { started } from './impersonationSlice.js';
import { tenantService } from './tenantService.js';
import { impersonationService } from './impersonationService.js';
import { auditService } from './auditService.js';
import * as screens from '@shell/screens';

vi.mock('./tenantService.js', () => ({
  tenantService: {
    get: vi.fn(), setModules: vi.fn(), setStatus: vi.fn(), setPlan: vi.fn(), setAi: vi.fn(),
    applyTemplate: vi.fn(), aiFeedback: vi.fn(), listUsers: vi.fn(), changeAdmin: vi.fn(),
  },
}));
vi.mock('./impersonationService.js', () => ({
  impersonationService: { open: vi.fn(), close: vi.fn() },
}));
vi.mock('./auditService.js', () => ({
  auditService: { search: vi.fn() },
}));

const globex = {
  tenant_id: 'tenant-globex',
  name: 'Globex',
  country_code: 'IN',
  timezone: 'Asia/Kolkata',
  status: 'ACTIVE',
  modules: ['HRMS', 'PAYROLL'],
  created_at: '2026-09-01T00:00:00Z',
  current_period_end: null,
  user_count: 4,
  employee_count: 12,
  employee_limit: 50,
  plan: null,
  support_plan: null,
};

function setup({ overview = globex, session = null } = {}) {
  tenantService.get.mockResolvedValue(overview);
  const store = configureStore({ reducer: { impersonation: impersonationReducer } });
  if (session) store.dispatch(started(session));
  render(
    <Provider store={store}>
      <MemoryRouter initialEntries={[`/admin/tenants/${overview.tenant_id}`]}>
        <Routes>
          <Route path="/admin/tenants/:id" element={<TenantDetail />} />
        </Routes>
      </MemoryRouter>
    </Provider>,
  );
  return store;
}

function renderBare(id) {
  const store = configureStore({ reducer: { impersonation: impersonationReducer } });
  render(
    <Provider store={store}>
      <MemoryRouter initialEntries={[`/admin/tenants/${id}`]}>
        <Routes>
          <Route path="/admin/tenants/:id" element={<TenantDetail />} />
        </Routes>
      </MemoryRouter>
    </Provider>,
  );
}

function confirmDialog() {
  return document.querySelector('.ant-modal-confirm');
}

function confirmOk(label) {
  fireEvent.click(within(confirmDialog()).getByRole('button', { name: label }));
}

describe('TenantDetail', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    vi.spyOn(screens, 'useCan').mockImplementation((code) => code === 'core.tenant.impersonate');
    tenantService.setModules.mockResolvedValue({});
    tenantService.setStatus.mockResolvedValue({});
    tenantService.setPlan.mockResolvedValue({});
    tenantService.setAi.mockResolvedValue({});
    tenantService.aiFeedback.mockRejectedValue({ status: 404 });
    tenantService.listUsers.mockResolvedValue([]);
    auditService.search.mockResolvedValue({ content: [], totalElements: 0 });
    document.body.querySelectorAll('.ant-modal-root').forEach((n) => n.remove());
  });

  it('asks before revoking a module, and only then calls setModules', async () => {
    setup();
    const hrms = await screen.findByRole('switch', { name: 'Module HRMS' });
    fireEvent.click(hrms);

    await waitFor(() => expect(confirmDialog()).not.toBeNull());
    expect(confirmDialog().textContent).toMatch(/Revoke HRMS from Globex/);
    expect(tenantService.setModules).not.toHaveBeenCalled();

    confirmOk('Revoke');
    await waitFor(() =>
      expect(tenantService.setModules).toHaveBeenCalledWith('tenant-globex', ['PAYROLL']),
    );
  });

  it('grants a module without asking', async () => {
    setup({ overview: { ...globex, modules: ['PAYROLL'] } });
    fireEvent.click(await screen.findByRole('switch', { name: 'Module HRMS' }));
    await waitFor(() =>
      expect(tenantService.setModules).toHaveBeenCalledWith('tenant-globex', ['PAYROLL', 'HRMS']),
    );
    expect(confirmDialog()).toBeNull();
  });

  it('asks before suspending, and only then calls setStatus', async () => {
    setup();
    const select = await screen.findByRole('combobox', { name: 'Subscription status' });
    fireEvent.mouseDown(select);
    fireEvent.click(await screen.findByTitle('SUSPENDED'));

    await waitFor(() => expect(confirmDialog()).not.toBeNull());
    expect(tenantService.setStatus).not.toHaveBeenCalled();

    confirmOk('Suspend');
    await waitFor(() =>
      expect(tenantService.setStatus).toHaveBeenCalledWith('tenant-globex', 'SUSPENDED'),
    );
  });

  it('"Act as" opens a session by email and reason and dispatches started', async () => {
    impersonationService.open.mockResolvedValue({
      sessionId: 'sess-1',
      tenantId: 'tenant-globex',
      userAccountId: 'ua-1',
      userEmail: 'admin@globex.local',
      expiresAt: '2026-10-03T10:30:00Z',
    });
    const store = setup();

    fireEvent.change(await screen.findByLabelText("User's email"), {
      target: { value: 'admin@globex.local' },
    });
    fireEvent.change(screen.getByLabelText('Reason'), { target: { value: 'ticket 42' } });
    fireEvent.click(screen.getByRole('button', { name: 'Act as' }));

    await waitFor(() =>
      expect(impersonationService.open).toHaveBeenCalledWith(
        'tenant-globex',
        { email: 'admin@globex.local' },
        'ticket 42',
      ),
    );
    await waitFor(() =>
      expect(store.getState().impersonation.session).toEqual({
        sessionId: 'sess-1',
        tenantId: 'tenant-globex',
        tenantName: 'Globex',
        userLabel: 'admin@globex.local',
        expiresAt: '2026-10-03T10:30:00Z',
      }),
    );
  });

  it('with zero user accounts hides the email, reads "Set up as admin", then links to the invitation form', async () => {
    impersonationService.open.mockResolvedValue({
      sessionId: 'sess-2',
      tenantId: 'tenant-globex',
      userAccountId: null,
      userEmail: null,
      expiresAt: '2026-10-03T10:30:00Z',
    });
    const store = setup({ overview: { ...globex, user_count: 0 } });

    await screen.findByRole('button', { name: 'Set up as admin' });
    expect(screen.queryByLabelText("User's email")).toBeNull();

    fireEvent.change(screen.getByLabelText('Reason'), { target: { value: 'onboarding' } });
    fireEvent.click(screen.getByRole('button', { name: 'Set up as admin' }));

    await waitFor(() =>
      expect(impersonationService.open).toHaveBeenCalledWith('tenant-globex', null, 'onboarding'),
    );
    const link = await screen.findByRole('link', { name: /first admin/i });
    expect(link.getAttribute('href')).toBe(INVITATION_FORM_PATH);
    expect(store.getState().impersonation.session.sessionId).toBe('sess-2');
  });

  it('disables the audit tab, with the hint, while no session for this tenant is live', async () => {
    setup();
    const auditTab = await screen.findByRole('tab', { name: 'Audit' });
    expect(auditTab.getAttribute('aria-disabled')).toBe('true');
    expect(screen.getByText(/Audit opens while you act in this tenant/)).toBeDefined();
    expect(auditService.search).not.toHaveBeenCalled();
  });

  it('enables the audit tab and reads the trail once a session for this tenant is live', async () => {
    setup({
      session: {
        sessionId: 'sess-1',
        tenantId: 'tenant-globex',
        tenantName: 'Globex',
        userLabel: 'admin@globex.local',
        expiresAt: '2026-10-03T10:30:00Z',
      },
    });
    const auditTab = await screen.findByRole('tab', { name: 'Audit' });
    expect(auditTab.getAttribute('aria-disabled')).toBe('false');
    fireEvent.click(auditTab);
    await waitFor(() => expect(auditService.search).toHaveBeenCalledWith({ page: 0, size: 20 }));
  });

  it("keeps the acting message, the invitation link and the audit tab once the feed is the target's", async () => {
    // While acting, the feed is the target user's and never carries core.tenant.impersonate.
    screens.useCan.mockImplementation(() => false);
    setup({
      overview: { ...globex, user_count: 0 },
      session: {
        sessionId: 'sess-2',
        tenantId: 'tenant-globex',
        tenantName: 'Globex',
        userLabel: 'setup admin (no user yet)',
        expiresAt: '2026-10-03T10:30:00Z',
      },
    });

    expect(await screen.findByText(/You are acting as setup admin \(no user yet\) in Globex/)).toBeDefined();
    const link = screen.getByRole('link', { name: /first admin/i });
    expect(link.getAttribute('href')).toBe(INVITATION_FORM_PATH);
    expect(screen.queryByLabelText('Reason')).toBeNull();
    expect(screen.queryByRole('button', { name: 'Set up as admin' })).toBeNull();
    const auditTab = screen.getByRole('tab', { name: 'Audit' });
    expect(auditTab.getAttribute('aria-disabled')).toBe('false');
  });

  it('hides the act-as card without the permission and with no session here', async () => {
    screens.useCan.mockImplementation(() => false);
    setup();
    await screen.findByRole('tab', { name: 'Audit' });
    expect(screen.queryByLabelText('Reason')).toBeNull();
    expect(screen.queryByText(/You are acting as/)).toBeNull();
  });

  it('W-73.9: "Apply country template" applies it and says what was added and what was left alone', async () => {
    tenantService.applyTemplate.mockResolvedValue({
      countryCode: 'IN',
      applied: ['holidays', 'statutory'],
      skipped: ['salary_components'],
    });
    setup();
    fireEvent.click(await screen.findByRole('button', { name: 'Apply country template' }));

    await waitFor(() => expect(tenantService.applyTemplate).toHaveBeenCalledWith('tenant-globex'));
    expect(
      await screen.findByText(
        'Added holidays, EPF and ESI. Left alone, already set up or module not held: salary components.',
      ),
    ).toBeDefined();
  });

  it('shows the platform tenant with its tag and no switches, status or act-as', async () => {
    setup({ overview: { ...globex, tenant_id: '00000000-0000-0000-0000-000000000001', name: 'Infinevo', modules: [] } });
    const title = await screen.findAllByText('Infinevo');
    expect(title.length).toBeGreaterThan(0);
    expect(screen.getByText('platform')).toBeDefined();
    expect(screen.queryByRole('switch')).toBeNull();
    expect(screen.queryByRole('combobox', { name: 'Subscription status' })).toBeNull();
    expect(screen.queryByRole('button', { name: 'Act as' })).toBeNull();
    expect(within(document.body).queryByText('Act as')).toBeNull();
    expect(screen.queryByRole('button', { name: 'Apply country template' })).toBeNull();
    expect(screen.queryByRole('combobox', { name: 'Plan' })).toBeNull();
    expect(screen.queryByRole('spinbutton', { name: 'Employee limit' })).toBeNull();
    expect(document.getElementById('btn-save-plan')).toBeNull();
    expect(screen.queryByRole('spinbutton', { name: 'Monthly request cap' })).toBeNull();
    expect(document.getElementById('btn-save-ai')).toBeNull();
    expect(screen.queryByText('Administrators')).toBeNull();
    expect(screen.queryByRole('button', { name: 'Change administrator' })).toBeNull();
    expect(tenantService.listUsers).not.toHaveBeenCalled();
  });

  it('W-128: shows the Administrators card for a customer tenant', async () => {
    setup();
    expect(await screen.findByText('Administrators')).toBeDefined();
    await waitFor(() => expect(tenantService.listUsers).toHaveBeenCalledWith('tenant-globex'));
  });

  it('W-114.1: reads as off with no cap and "Used this month: 0" when the overview has no AI fields', async () => {
    setup();
    const toggle = await screen.findByRole('switch', { name: 'AI helper' });
    expect(toggle.getAttribute('aria-checked')).toBe('false');
    expect(screen.getByRole('spinbutton', { name: 'Monthly request cap' }).value).toBe('');
    expect(screen.getByText('Used this month: 0')).toBeDefined();
    expect(document.getElementById('btn-save-ai').disabled).toBe(false);
  });

  it('W-114.1: shows this month\'s usage against the cap', async () => {
    setup({
      overview: { ...globex, ai_enabled: true, ai_monthly_request_cap: 500, ai_usage_this_month: 12 },
    });
    expect(await screen.findByText('Used this month: 12 of 500')).toBeDefined();
    expect(screen.getByRole('switch', { name: 'AI helper' }).getAttribute('aria-checked')).toBe('true');
    expect(screen.getByRole('spinbutton', { name: 'Monthly request cap' }).value).toBe('500');
  });

  it('W-114.25: shows how the answers were rated, counts only', async () => {
    tenantService.aiFeedback.mockResolvedValue({
      up: 41,
      down: 6,
      downByReason: { WRONG_FIGURE: 2, DID_NOT_ANSWER: 3, OTHER: 0, NONE: 1 },
    });
    setup();
    expect(
      await screen.findByText('Answers rated: 41 up · 6 down (2 wrong figure · 3 did not answer)'),
    ).toBeDefined();
    expect(tenantService.aiFeedback).toHaveBeenCalledWith('tenant-globex');
  });

  it('W-114.25: nothing rated down shows the two counts alone', async () => {
    tenantService.aiFeedback.mockResolvedValue({ up: 0, down: 0, downByReason: {} });
    setup();
    expect(await screen.findByText('Answers rated: 0 up · 0 down')).toBeDefined();
  });

  it('W-114.25: a 404 from the counts hides the line and the card still shows', async () => {
    tenantService.aiFeedback.mockRejectedValue({ status: 404 });
    setup();
    expect(await screen.findByRole('switch', { name: 'AI helper' })).toBeDefined();
    await waitFor(() => expect(tenantService.aiFeedback).toHaveBeenCalled());
    expect(screen.queryByText(/Answers rated/)).toBeNull();
  });

  it('W-114.24: shows the tokens of this month in Indian grouping and the estimated cost', async () => {
    setup({
      overview: {
        ...globex,
        ai_enabled: true,
        ai_monthly_request_cap: 500,
        ai_usage_this_month: 12,
        ai_input_tokens_this_month: 124500,
        ai_output_tokens_this_month: 18200,
        ai_cached_input_tokens_this_month: 0,
        ai_estimated_cost_this_month: '0.09',
        ai_cost_currency: 'USD',
      },
    });
    expect(await screen.findByText('Tokens this month: 1,24,500 in · 18,200 out')).toBeDefined();
    expect(screen.getByText('Estimated cost this month: USD 0.09')).toBeDefined();
    expect(screen.queryByText('80% of the cap used')).toBeNull();
    expect(screen.queryByText('Cap reached')).toBeNull();
  });

  it('W-114.24: the orange tag at 400 of 500 and not at 399', async () => {
    setup({ overview: { ...globex, ai_enabled: true, ai_monthly_request_cap: 500, ai_usage_this_month: 400 } });
    expect(await screen.findByText('80% of the cap used')).toBeDefined();
    expect(screen.queryByText('Cap reached')).toBeNull();
  });

  it('W-114.24: no tag at 399 of 500', async () => {
    setup({ overview: { ...globex, ai_enabled: true, ai_monthly_request_cap: 500, ai_usage_this_month: 399 } });
    expect(await screen.findByText('Used this month: 399 of 500')).toBeDefined();
    expect(screen.queryByText('80% of the cap used')).toBeNull();
  });

  it('W-114.24: "Cap reached" at 500 of 500, without the orange tag', async () => {
    setup({ overview: { ...globex, ai_enabled: true, ai_monthly_request_cap: 500, ai_usage_this_month: 500 } });
    expect(await screen.findByText('Cap reached')).toBeDefined();
    expect(screen.queryByText('80% of the cap used')).toBeNull();
  });

  it('W-114.24: no token or cost fields read as zeros, with no tag', async () => {
    setup();
    expect(await screen.findByText('Tokens this month: 0 in · 0 out')).toBeDefined();
    expect(screen.getByText('Estimated cost this month: USD 0.00')).toBeDefined();
    expect(screen.queryByText('80% of the cap used')).toBeNull();
    expect(screen.queryByText('Cap reached')).toBeNull();
  });

  it('W-114.1: disables Save while the switch is on and the cap is empty', async () => {
    setup();
    fireEvent.click(await screen.findByRole('switch', { name: 'AI helper' }));
    expect(document.getElementById('btn-save-ai').disabled).toBe(true);
    fireEvent.change(screen.getByRole('spinbutton', { name: 'Monthly request cap' }), {
      target: { value: '500' },
    });
    expect(document.getElementById('btn-save-ai').disabled).toBe(false);
  });

  it('W-114.1: switching on asks first, and only then calls setAi, then reloads', async () => {
    setup();
    fireEvent.click(await screen.findByRole('switch', { name: 'AI helper' }));
    fireEvent.change(screen.getByRole('spinbutton', { name: 'Monthly request cap' }), {
      target: { value: '500' },
    });
    fireEvent.click(document.getElementById('btn-save-ai'));

    await waitFor(() => expect(confirmDialog()).not.toBeNull());
    expect(confirmDialog().textContent).toMatch(
      /The AI helper sends this customer's questions to the AI model\. Switch on\?/,
    );
    expect(tenantService.setAi).not.toHaveBeenCalled();

    confirmOk('Switch on');
    await waitFor(() =>
      expect(tenantService.setAi).toHaveBeenCalledWith('tenant-globex', {
        enabled: true,
        monthlyRequestCap: 500,
      }),
    );
    await waitFor(() => expect(tenantService.get).toHaveBeenCalledTimes(2));
  });

  it('W-114.1: switching off saves without asking and keeps the cap', async () => {
    setup({
      overview: { ...globex, ai_enabled: true, ai_monthly_request_cap: 500, ai_usage_this_month: 12 },
    });
    fireEvent.click(await screen.findByRole('switch', { name: 'AI helper' }));
    fireEvent.click(document.getElementById('btn-save-ai'));

    await waitFor(() =>
      expect(tenantService.setAi).toHaveBeenCalledWith('tenant-globex', {
        enabled: false,
        monthlyRequestCap: 500,
      }),
    );
    expect(confirmDialog()).toBeNull();
  });

  it('W-84.1: shows the employee count against the limit, in the overview and the Plan card', async () => {
    setup();
    expect(await screen.findByText('Employees: 12 of 50')).toBeDefined();
    expect(screen.getByText('12 / 50')).toBeDefined();
  });

  it('W-84.1: reads "no limit" without a limit, and the overview shows the bare count', async () => {
    setup({ overview: { ...globex, employee_limit: null } });
    expect(await screen.findByText('Employees: 12, no limit')).toBeDefined();
    expect(screen.getByText('12')).toBeDefined();
  });

  it('W-84.1: marks the count red when the tenant is over its limit', async () => {
    setup({ overview: { ...globex, employee_count: 55 } });
    const line = await screen.findByText('Employees: 55 of 50');
    expect(line.closest('.ant-typography-danger')).not.toBeNull();
  });

  it('W-84.1: starts from the saved plan, support plan and limit', async () => {
    setup({ overview: { ...globex, plan: 'ENTERPRISE', support_plan: 'STANDARD' } });
    const card = (await screen.findByRole('combobox', { name: 'Plan' })).closest('.ant-card');
    expect(within(card).getByTitle('Enterprise')).toBeDefined();
    expect(within(card).getByTitle('Standard')).toBeDefined();
    expect(screen.getByRole('spinbutton', { name: 'Employee limit' }).value).toBe('50');
  });

  it('W-84.1: "Save plan" sends the picked plan, support plan and limit, then reloads', async () => {
    setup({ overview: { ...globex, employee_limit: null } });
    fireEvent.mouseDown(await screen.findByRole('combobox', { name: 'Plan' }));
    fireEvent.click(await screen.findByTitle('Growth'));
    fireEvent.mouseDown(screen.getByRole('combobox', { name: 'Support plan' }));
    fireEvent.click(await screen.findByTitle('Priority'));
    fireEvent.change(screen.getByRole('spinbutton', { name: 'Employee limit' }), { target: { value: '50' } });
    fireEvent.click(screen.getByRole('button', { name: 'Save plan' }));

    await waitFor(() =>
      expect(tenantService.setPlan).toHaveBeenCalledWith('tenant-globex', {
        plan: 'GROWTH',
        supportPlan: 'PRIORITY',
        employeeLimit: 50,
      }),
    );
    expect(confirmDialog()).toBeNull();
    await waitFor(() => expect(tenantService.get).toHaveBeenCalledTimes(2));
  });

  it('W-84.1: clearing the limit sends employeeLimit null', async () => {
    setup();
    const limit = await screen.findByRole('spinbutton', { name: 'Employee limit' });
    fireEvent.change(limit, { target: { value: '' } });
    fireEvent.click(screen.getByRole('button', { name: 'Save plan' }));

    await waitFor(() =>
      expect(tenantService.setPlan).toHaveBeenCalledWith('tenant-globex', {
        plan: null,
        supportPlan: null,
        employeeLimit: null,
      }),
    );
  });

  it('W-84.1: asks before setting a limit below the headcount, and only then calls setPlan', async () => {
    setup();
    fireEvent.change(await screen.findByRole('spinbutton', { name: 'Employee limit' }), {
      target: { value: '10' },
    });
    fireEvent.click(screen.getByRole('button', { name: 'Save plan' }));

    await waitFor(() => expect(confirmDialog()).not.toBeNull());
    expect(confirmDialog().textContent).toMatch(/Set the limit below current headcount\?/);
    expect(confirmDialog().textContent).toMatch(
      /Globex has 12 employees\. Nobody is removed; adding or reactivating an employee is blocked until the count falls below 10\./,
    );
    expect(tenantService.setPlan).not.toHaveBeenCalled();

    confirmOk('Set limit');
    await waitFor(() =>
      expect(tenantService.setPlan).toHaveBeenCalledWith('tenant-globex', {
        plan: null,
        supportPlan: null,
        employeeLimit: 10,
      }),
    );
  });

  it('shows NotFound only for a 404 (D-85)', async () => {
    tenantService.get.mockRejectedValue(Object.assign(new Error('No such tenant'), { status: 404 }));
    renderBare('nope');
    expect(await screen.findByText('404')).toBeDefined();
    expect(screen.queryByRole('button', { name: /retry/i })).toBeNull();
  });

  it('shows the server message with Retry for a 500, not NotFound (D-85)', async () => {
    tenantService.get
      .mockRejectedValueOnce(Object.assign(new Error('Database unavailable'), { status: 500 }))
      .mockResolvedValue(globex);
    renderBare('tenant-globex');
    expect(await screen.findByText('Database unavailable')).toBeDefined();
    expect(screen.queryByText('404')).toBeNull();
    fireEvent.click(screen.getByRole('button', { name: /retry/i }));
    expect(await screen.findByRole('switch', { name: 'Module HRMS' })).toBeDefined();
    expect(tenantService.get).toHaveBeenCalledTimes(2);
  });
});
