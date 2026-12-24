import React, { lazy } from 'react';
import { Navigate } from 'react-router-dom';
import payrunReducer from './payrun/payrunSlice.js';
import taxReducer from './tax/taxSlice.js';
import salaryReducer from './salary/salarySlice.js';
import settingsReducer from './settings/settingsSlice.js';
import { currentFy } from './tax/financialYear.js';

const RunList = lazy(() =>
  import('./payrun/RunList.jsx').then((m) => ({ default: m.RunList }))
);
const OffCycleCreate = lazy(() =>
  import('./payrun/OffCycleCreate.jsx').then((m) => ({ default: m.OffCycleCreate }))
);
const RunPage = lazy(() =>
  import('./payrun/RunPage.jsx').then((m) => ({ default: m.RunPage }))
);

const SettingsLayout = lazy(() =>
  import('./settings/SettingsLayout.jsx').then((m) => ({ default: m.SettingsLayout }))
);
const PayScheduleScreen = lazy(() =>
  import('./settings/PayScheduleScreen.jsx').then((m) => ({ default: m.PayScheduleScreen }))
);
const EpfScreen = lazy(() =>
  import('./settings/EpfScreen.jsx').then((m) => ({ default: m.EpfScreen }))
);
const EsiScreen = lazy(() =>
  import('./settings/EsiScreen.jsx').then((m) => ({ default: m.EsiScreen }))
);
const ProfessionalTaxScreen = lazy(() =>
  import('./settings/ProfessionalTaxScreen.jsx').then((m) => ({ default: m.ProfessionalTaxScreen }))
);
const SettingsIndexRedirect = lazy(() =>
  import('./settings/SettingsLayout.jsx').then((m) => ({ default: m.SettingsIndexRedirect }))
);
const TdsSettingsTabs = lazy(() =>
  import('./settings/TdsSettingsTabs.jsx').then((m) => ({ default: m.TdsSettingsTabs }))
);
const FbpPlanScreen = lazy(() =>
  import('./settings/FbpPlanScreen.jsx').then((m) => ({ default: m.FbpPlanScreen }))
);
const FbpDeclarationTab = lazy(() =>
  import('./settings/FbpDeclarationTab.jsx').then((m) => ({ default: m.FbpDeclarationTab }))
);
const GuidedStatutorySetup = lazy(() =>
  import('./settings/GuidedStatutorySetup.jsx').then((m) => ({ default: m.GuidedStatutorySetup }))
);
const BankFileTemplates = lazy(() =>
  import('./settings/BankFileTemplates.jsx').then((m) => ({ default: m.BankFileTemplates }))
);

const TaxWindowScreen = lazy(() =>
  import('./tax/TaxWindowScreen.jsx').then((m) => ({ default: m.TaxWindowScreen }))
);
const OfficerDeclarationView = lazy(() =>
  import('./tax/OfficerDeclarationView.jsx').then((m) => ({ default: m.OfficerDeclarationView }))
);
const DeclarationPage = lazy(() =>
  import('./tax/DeclarationPage.jsx').then((m) => ({ default: m.DeclarationPage }))
);
const Form16Page = lazy(() =>
  import('./form16/Form16Page.jsx').then((m) => ({ default: m.Form16Page }))
);
const Form131Page = lazy(() =>
  import('./form131/Form131Page.jsx').then((m) => ({ default: m.Form131Page }))
);
const ProofQueuePage = lazy(() =>
  import('./proof/ProofQueuePage.jsx').then((m) => ({ default: m.ProofQueuePage }))
);
const TaxRecalcFailuresPage = lazy(() =>
  import('./tax/TaxRecalcFailuresPage.jsx').then((m) => ({ default: m.TaxRecalcFailuresPage }))
);
const PayeesAndBillsPage = lazy(() =>
  import('./payees/PayeesAndBillsPage.jsx').then((m) => ({ default: m.PayeesAndBillsPage }))
);
const Form24QPage = lazy(() =>
  import('./form24q/Form24QPage.jsx').then((m) => ({ default: m.Form24QPage }))
);
const PriorPayrollPage = lazy(() =>
  import('./priorpayroll/PriorPayrollPage.jsx').then((m) => ({ default: m.PriorPayrollPage }))
);

const ClaimList = lazy(() =>
  import('./claims/ClaimList.jsx').then((m) => ({ default: m.ClaimList }))
);
const ClaimDetail = lazy(() =>
  import('./claims/ClaimDetail.jsx').then((m) => ({ default: m.ClaimDetail }))
);
const DeductionList = lazy(() =>
  import('./claims/DeductionList.jsx').then((m) => ({ default: m.DeductionList }))
);
const MyClaimsPanel = lazy(() =>
  import('./claims/MyClaimsPanel.jsx').then((m) => ({ default: m.MyClaimsPanel }))
);

const SettlementList = lazy(() =>
  import('./settlement/SettlementList.jsx').then((m) => ({ default: m.SettlementList }))
);
const SettlementStart = lazy(() =>
  import('./settlement/SettlementStart.jsx').then((m) => ({ default: m.SettlementStart }))
);
const SettlementPage = lazy(() =>
  import('./settlement/SettlementPage.jsx').then((m) => ({ default: m.SettlementPage }))
);
const MySettlement = lazy(() =>
  import('./settlement/MySettlement.jsx').then((m) => ({ default: m.MySettlement }))
);
const FinalSettlementSettings = lazy(() =>
  import('./settings/FinalSettlementSettings.jsx').then((m) => ({ default: m.FinalSettlementSettings }))
);

const DashboardPage = lazy(() =>
  import('./dashboard/DashboardPage.jsx').then((m) => ({ default: m.DashboardPage }))
);

const ComponentsScreen = lazy(() =>
  import('./salary/ComponentsScreen.jsx').then((m) => ({ default: m.ComponentsScreen }))
);
const SalaryTab = lazy(() =>
  import('./salary/SalaryTab.jsx').then((m) => ({ default: m.SalaryTab }))
);

// Payroll module entry point (W-45 §5, W-47.1a §5, W-47.1b §5, §5a, W-47.2 §5, W-47.3 §5, W-47.4 §5, W-47.5 §5, W-47.6 §5).
export const routes = [
  { path: '/payroll/dashboard', element: React.createElement(DashboardPage) },
  { path: '/payroll/runs', element: React.createElement(RunList) },
  { path: '/payroll/runs/new-off-cycle', element: React.createElement(OffCycleCreate) },
  { path: '/payroll/runs/:id', element: React.createElement(RunPage) },
  // W-90.4: final settlements. The static 'new' path outranks ':id' in the router.
  { path: '/payroll/settlements', element: React.createElement(SettlementList) },
  { path: '/payroll/settlements/new', element: React.createElement(SettlementStart) },
  { path: '/payroll/settlements/:id', element: React.createElement(SettlementPage) },
  // D-64: the menu item's path; the settings screens sit beneath it and open on the pay schedule, or for HR
  // (payroll.tds_rate.manage without payroll.settings.manage) on TDS → Consultant rates.
  { path: '/payroll/settings', element: React.createElement(SettingsIndexRedirect) },
  {
    path: '/payroll/settings/pay-schedule',
    element: React.createElement(SettingsLayout, null, React.createElement(PayScheduleScreen)),
  },
  {
    path: '/payroll/settings/epf',
    element: React.createElement(SettingsLayout, null, React.createElement(EpfScreen)),
  },
  {
    path: '/payroll/settings/esi',
    element: React.createElement(SettingsLayout, null, React.createElement(EsiScreen)),
  },
  {
    path: '/payroll/settings/professional-tax',
    element: React.createElement(SettingsLayout, null, React.createElement(ProfessionalTaxScreen)),
  },
  // TDS: Salary TDS, the deductor (W-89) and the consultant rates (W-125.5) as inner tabs, each at its own path.
  {
    path: '/payroll/settings/tds',
    element: React.createElement(SettingsLayout, null, React.createElement(TdsSettingsTabs)),
  },
  {
    path: '/payroll/settings/tds/deductor',
    element: React.createElement(SettingsLayout, null, React.createElement(TdsSettingsTabs)),
  },
  {
    path: '/payroll/settings/tds/rates',
    element: React.createElement(SettingsLayout, null, React.createElement(TdsSettingsTabs)),
  },
  {
    path: '/payroll/settings/final-settlement',
    element: React.createElement(SettingsLayout, null, React.createElement(FinalSettlementSettings)),
  },
  {
    path: '/payroll/settings/bank-files',
    element: React.createElement(SettingsLayout, null, React.createElement(BankFileTemplates)),
  },
  {
    path: '/payroll/settings/guided-setup',
    element: React.createElement(SettingsLayout, null, React.createElement(GuidedStatutorySetup)),
  },
  {
    path: '/payroll/settings/fbp',
    element: React.createElement(SettingsLayout, null, React.createElement(FbpPlanScreen)),
  },
  {
    path: '/payroll/settings/tax-declaration',
    element: React.createElement(SettingsLayout, null, React.createElement(TaxWindowScreen)),
  },
  {
    path: '/payroll/settings/tax-declaration/:year',
    element: React.createElement(SettingsLayout, null, React.createElement(TaxWindowScreen)),
  },
  {
    path: '/employees/:employeeId/tax-declaration/:fy',
    element: React.createElement(OfficerDeclarationView),
  },
  { path: '/payroll/components', element: React.createElement(ComponentsScreen) },
  { path: '/payroll/prior-payroll', element: React.createElement(PriorPayrollPage) },
  { path: '/payroll/claims', element: React.createElement(ClaimList) },
  {
    path: '/payroll/claims/:id',
    mountWith: '/approvals',
    element: React.createElement(ClaimDetail),
  },
  { path: '/payroll/deductions', element: React.createElement(DeductionList) },
  // D-152: the verification queue and chase list, the payroll.proofs menu item (W-47.3c).
  { path: '/payroll/proof-of-investment', element: React.createElement(ProofQueuePage) },
  // A reviewer opens one proof from the approvals inbox (itemRoutes.js), so it mounts with /approvals too.
  {
    path: '/payroll/proof-of-investment/:proofId',
    mountWith: '/approvals',
    element: React.createElement(ProofQueuePage),
  },
  // D-151: the menu item payroll.tax_recalc_failures names this path, so the feed mounts it.
  { path: '/payroll/tax/recalc-failures', element: React.createElement(TaxRecalcFailuresPage) },
  {
    path: '/payroll/tax/form-16',
    element: React.createElement(Form16Page),
    mountWith: ['/payroll/runs', '/payroll/dashboard', '/payroll/settings'],
  },
  // W-125.11: Form 131 TDS statement per payee per quarter; menu item `payroll.form_131`.
  { path: '/payroll/tax/form-131', element: React.createElement(Form131Page) },
  {
    path: '/payroll/form-16',
    element: React.createElement(Navigate, { to: '/payroll/tax/form-16', replace: true }),
    mountWith: ['/payroll/runs', '/payroll/dashboard', '/payroll/settings'],
  },
  {
    path: '/payroll/settings/form-16',
    element: React.createElement(Navigate, { to: '/payroll/tax/form-16', replace: true }),
    mountWith: ['/payroll/runs', '/payroll/dashboard', '/payroll/settings'],
  },
  {
    path: '/payroll/tax/tds-return',
    element: React.createElement(Form24QPage),
  },
  // The old TDS deductor and TDS rates settings pages, now sections of the TDS tab; bookmarks still land.
  {
    path: '/payroll/settings/tds-deductor',
    element: React.createElement(Navigate, { to: '/payroll/settings/tds/deductor', replace: true }),
  },
  {
    path: '/payroll/settings/tds-rates',
    element: React.createElement(Navigate, { to: '/payroll/settings/tds/rates', replace: true }),
  },
  // Payees and bills, menu item `payroll.payees`: the payees (W-125.6), their bills (W-125.7) and the TDS deductions,
  // one tab per path.
  { path: '/payroll/payees', element: React.createElement(PayeesAndBillsPage) },
  { path: '/payroll/payees/bills', element: React.createElement(PayeesAndBillsPage) },
  { path: '/payroll/payees/tds-deductions', element: React.createElement(PayeesAndBillsPage) },
  // The old Payee bills page, now the Bills tab; mounted with Payees and bills.
  {
    path: '/payroll/payee-bills',
    element: React.createElement(Navigate, { to: '/payroll/payees/bills', replace: true }),
    mountWith: '/payroll/payees',
  },
];

export const reducers = {
  payrun: payrunReducer,
  tax: taxReducer,
  salary: salaryReducer,
  settings: settingsReducer,
};

// Components the `/me` portal mounts by panel code (W-47.3 §5, §14 decision 1; W-47.4 §5). Lazy, so the
// portal renders them inside a Suspense boundary, as AppShell does for routes.
export const portalPanels = [
  { code: 'taxDeclaration', component: DeclarationPage },
  { code: 'claims', component: MyClaimsPanel },
  { code: 'fbp', component: FbpDeclarationTab },
  // W-90.4: the leaver's own statement, at /me/settlement.
  { code: 'settlement', component: MySettlement },
];

// Employee page tabs exported for shell composition (W-47.1a §5, W-47.1b §5, §5a).
export const employeeTabs = [
  {
    key: 'salary',
    label: 'Salary',
    action: 'payroll.salary.read',
    component: SalaryTab,
    render: ({ employee }) => React.createElement(SalaryTab, { employeeId: employee?.id, employee }),
  },
  {
    key: 'fbp',
    label: 'FBP',
    action: 'payroll.fbp.read',
    component: FbpDeclarationTab,
    render: ({ employee }) => React.createElement(FbpDeclarationTab, { employeeId: employee?.id }),
  },
  {
    key: 'tax-declaration',
    label: 'Tax declaration',
    action: 'payroll.tax_declaration.read',
    component: OfficerDeclarationView,
    render: ({ employee }) =>
      React.createElement(OfficerDeclarationView, {
        employeeId: employee?.id,
        fy: currentFy(),
      }),
  },
];

const PublicPayslip = lazy(() =>
  import('./payslip/PublicPayslip.jsx').then((m) => ({ default: m.PublicPayslip }))
);

// Anonymous public routes served without bearer authentication (W-36.2 §4 / Defect #7).
export const publicRoutes = [
  { path: '/public/payslips', element: React.createElement(PublicPayslip) },
];

