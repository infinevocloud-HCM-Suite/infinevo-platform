import { Navigate, useLocation, useNavigate } from 'react-router-dom';
import { Tabs } from 'antd';
import { useCan } from '@shell/screens';
import { TdsScreen } from './TdsScreen.jsx';
import { TdsDeductorSettings } from './TdsDeductorSettings.jsx';
import { TdsRatesScreen } from './TdsRatesScreen.jsx';

export const TDS_SALARY_PATH = '/payroll/settings/tds';
export const TDS_DEDUCTOR_PATH = '/payroll/settings/tds/deductor';
export const TDS_RATES_PATH = '/payroll/settings/tds/rates';

/** The sections of Payroll settings → TDS. `managersOnly` sections need `payroll.settings.manage`. */
export const TDS_SECTIONS = [
  { key: TDS_SALARY_PATH, label: 'Salary TDS', managersOnly: true, Content: TdsScreen },
  { key: TDS_DEDUCTOR_PATH, label: 'Deductor', managersOnly: true, Content: TdsDeductorSettings },
  { key: TDS_RATES_PATH, label: 'Consultant rates', managersOnly: false, Content: TdsRatesScreen },
];

/**
 * The sections this user sees: all three for a holder of `payroll.settings.manage`; only Consultant rates for anyone
 * else (HR, who holds `payroll.tds_rate.manage` and reaches Payroll settings for it alone, W-125.5 §4).
 */
export function visibleTdsSections(canManageSettings) {
  return canManageSettings ? TDS_SECTIONS : TDS_SECTIONS.filter((s) => !s.managersOnly);
}

/**
 * Payroll settings → TDS: Salary TDS, the deductor and the consultant and contractor rates as inner tabs, each at its
 * own path. A path this user may not see lands on the first section they may.
 */
export function TdsSettingsTabs() {
  const location = useLocation();
  const navigate = useNavigate();
  const sections = visibleTdsSections(useCan('payroll.settings.manage'));
  const path = location.pathname.replace(/\/+$/, '');
  const active = sections.find((s) => s.key === path);

  if (!active) return <Navigate to={sections[0].key} replace />;

  const { Content } = active;
  return (
    <>
      <Tabs
        activeKey={active.key}
        onChange={(key) => navigate(key)}
        items={sections.map((s) => ({ key: s.key, label: s.label }))}
      />
      <Content />
    </>
  );
}

export default TdsSettingsTabs;
