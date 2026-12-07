import { Tabs, theme } from 'antd';
import { useLocation, useNavigate } from 'react-router-dom';
import { PageHeader } from '@shared/ui/PageHeader.jsx';
import { PayeesPage } from './PayeesPage.jsx';
import { PayeeBillsPage } from '../payeebills/PayeeBillsPage.jsx';
import { TdsDeductionsTab } from '../payeebills/TdsDeductionsTab.jsx';

/** The tabs of Payroll → Payees and bills; the path is the tab, so a link or the helper can open one directly. */
export const PAYEE_TABS = [
  { key: '/payroll/payees', label: 'Payees' },
  { key: '/payroll/payees/bills', label: 'Bills' },
  { key: '/payroll/payees/tds-deductions', label: 'TDS deductions' },
];

/** The tab for a path; the Payees tab for the bare page path or anything unknown. */
export function payeeTabKey(pathname) {
  const path = (pathname || '').replace(/\/+$/, '');
  return PAYEE_TABS.find((t) => t.key === path)?.key || PAYEE_TABS[0].key;
}

const CONTENT = {
  '/payroll/payees': PayeesPage,
  '/payroll/payees/bills': PayeeBillsPage,
  '/payroll/payees/tds-deductions': TdsDeductionsTab,
};

/**
 * Payroll → Payees and bills: the payees (W-125.6), their bills (W-125.7, W-125.9) and the TDS deducted on them (the
 * ledger by quarter), one page with one header. Each tab keeps its own permission checks.
 */
export function PayeesAndBillsPage() {
  const { token } = theme.useToken();
  const location = useLocation();
  const navigate = useNavigate();
  const active = payeeTabKey(location.pathname);
  const Content = CONTENT[active];

  return (
    <div className="saas-page-container" style={{ padding: token.paddingLG, maxWidth: 1280, margin: '0 auto' }}>
      <PageHeader
        title="Payees and bills"
        subtitle="Consultants, contractors and directors paid outside the salary pay run: their PAN and TDS rate, their bills, and the TDS deducted."
      />
      <Tabs
        activeKey={active}
        onChange={(key) => navigate(key)}
        items={PAYEE_TABS.map((t) => ({ key: t.key, label: t.label }))}
      />
      <Content />
    </div>
  );
}

export default PayeesAndBillsPage;
