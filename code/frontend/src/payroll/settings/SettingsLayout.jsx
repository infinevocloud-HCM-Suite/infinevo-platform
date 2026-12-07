import PropTypes from 'prop-types';
import { useLocation, useNavigate, Navigate, Outlet } from 'react-router-dom';
import { Layout, Menu, Alert, Button, theme } from 'antd';
import { PageHeader } from '@shared/ui/PageHeader.jsx';
import { useCan } from '@shell/screens';
import {
  CalendarOutlined,
  SafetyCertificateOutlined,
  MedicineBoxOutlined,
  BankOutlined,
  GiftOutlined,
  FileDoneOutlined,
  FileTextOutlined,
  AuditOutlined,
  CompassOutlined,
  WalletOutlined,
  SolutionOutlined,
} from '@ant-design/icons';

const { Sider, Content } = Layout;

export const SETTINGS_MENU_ITEMS = [
  {
    key: '/payroll/settings/pay-schedule',
    icon: <CalendarOutlined />,
    label: 'Pay Schedule',
  },
  {
    key: '/payroll/settings/epf',
    icon: <SafetyCertificateOutlined />,
    label: 'EPF',
  },
  {
    key: '/payroll/settings/esi',
    icon: <MedicineBoxOutlined />,
    label: 'ESI',
  },
  {
    key: '/payroll/settings/professional-tax',
    icon: <BankOutlined />,
    label: 'Professional Tax',
  },
  {
    // Salary TDS, the deductor and the consultant rates, as inner tabs (TdsSettingsTabs).
    key: '/payroll/settings/tds',
    icon: <AuditOutlined />,
    label: 'TDS',
  },
  {
    key: '/payroll/settings/fbp',
    icon: <GiftOutlined />,
    label: 'Flexible Benefit Plan',
  },
  {
    key: '/payroll/settings/tax-declaration',
    icon: <FileDoneOutlined />,
    label: 'Tax declaration',
  },
  {
    key: '/payroll/settings/form-16',
    icon: <FileTextOutlined />,
    label: 'Form 16',
  },
  {
    key: '/payroll/settings/final-settlement',
    icon: <SolutionOutlined />,
    label: 'Final settlement',
  },
  {
    key: '/payroll/settings/bank-files',
    icon: <WalletOutlined />,
    label: 'Bank files',
  },
  {
    key: '/payroll/settings/guided-setup',
    icon: <CompassOutlined />,
    label: 'Guided Setup Wizard',
  },
];

export const TDS_KEY = '/payroll/settings/tds';

/** Where a user without `payroll.settings.manage` lands: the consultant rates under TDS. */
export const CONSULTANT_RATES_PATH = '/payroll/settings/tds/rates';

/**
 * The items this user sees (W-125.5 §4): every item for a holder of `payroll.settings.manage`; only TDS for anyone
 * else (HR holds `payroll.tds_rate.manage` and sees only Consultant rates inside it, TdsSettingsTabs).
 */
export function visibleSettingsItems(canManageSettings) {
  return canManageSettings ? SETTINGS_MENU_ITEMS : SETTINGS_MENU_ITEMS.filter((item) => item.key === TDS_KEY);
}

/**
 * The menu item path `/payroll/settings` (D-64): a settings manager opens on the pay schedule; anyone else (HR) on
 * the consultant rates, the one settings section they may use.
 */
export function SettingsIndexRedirect() {
  const canManage = useCan('payroll.settings.manage');
  return <Navigate to={canManage ? '/payroll/settings/pay-schedule' : CONSULTANT_RATES_PATH} replace />;
}

/** The item for a path: the longest key the path is, or sits under ('/tds/rates' belongs to '/tds'). */
export function selectedSettingsKey(items, pathname) {
  const matches = items.filter((item) => pathname === item.key || pathname.startsWith(item.key + '/'));
  matches.sort((a, b) => b.key.length - a.key.length);
  return matches[0]?.key || items[0]?.key;
}

export function SettingsLayout({ children }) {
  const location = useLocation();
  const navigate = useNavigate();
  const { token } = theme.useToken();
  const canManage = useCan('payroll.settings.manage');
  const items = visibleSettingsItems(canManage);

  const selectedKey = selectedSettingsKey(items, location.pathname);

  // Without payroll.settings.manage (HR, here for the consultant rates) every other settings screen would only meet a
  // 403, so a typed or bookmarked path to one lands on the consultant rates before anything loads.
  const underTds = location.pathname === TDS_KEY || location.pathname.startsWith(TDS_KEY + '/');
  if (!canManage && !underTds) return <Navigate to={CONSULTANT_RATES_PATH} replace />;

  return (
    <div className="saas-page-container fadeSlideUp" style={{ width: '100%' }}>
      <PageHeader
        title="Payroll Settings"
        subtitle="Configure organization-wide payroll schedules, statutory settings, and benefits."
        breadcrumbs={[
          { label: 'Payroll', to: '/payroll' },
          { label: 'Settings' },
        ]}
      />

      <Layout
        className="saas-card"
        style={{
          background: token.colorBgContainer,
          borderRadius: 14,
          border: `1px solid ${token.colorBorderSecondary}`,
          overflow: 'hidden',
          boxShadow: '0 4px 20px -2px rgba(15, 23, 42, 0.05)',
        }}
      >
        <Sider
          width={240}
          style={{
            background: token.colorBgContainer,
            borderRight: `1px solid ${token.colorBorderSecondary}`,
          }}
        >
          <Menu
            mode="inline"
            selectedKeys={[selectedKey]}
            items={items}
            onClick={({ key }) => navigate(key)}
            style={{ height: '100%', borderRight: 0, paddingTop: token.paddingXS }}
          />
        </Sider>

        <Content style={{ padding: token.paddingLG, minHeight: 520, background: token.colorBgContainer }}>
          {['/payroll/settings/epf', '/payroll/settings/esi', '/payroll/settings/professional-tax'].some((p) =>
            location.pathname.startsWith(p)
          ) &&
            !location.pathname.includes('/payroll/settings/guided-setup') && (
              <Alert
                message="First time setting up statutory compliance?"
                description={
                  <span>
                    Establish your EPF, ESI, and state Professional Tax rules in minutes with our step-by-step wizard.{' '}
                    <Button
                      type="link"
                      style={{ padding: 0 }}
                      onClick={() => navigate('/payroll/settings/guided-setup')}
                      data-testid="link-launch-guided-setup"
                    >
                      Launch Guided Setup Wizard →
                    </Button>
                  </span>
                }
                type="info"
                showIcon
                closable
                style={{ marginBottom: token.marginMD }}
                data-testid="banner-guided-setup"
              />
            )}
          {children || <Outlet />}
        </Content>
      </Layout>
    </div>
  );
}

SettingsLayout.propTypes = {
  children: PropTypes.node,
};
